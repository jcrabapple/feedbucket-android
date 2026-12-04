package me.ash.reader.domain.service

import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.ash.reader.domain.model.article.Article
import me.ash.reader.domain.model.article.UpdateDetection
import me.ash.reader.domain.model.feed.Feed
import me.ash.reader.domain.model.triage.AiCallLog
import me.ash.reader.domain.model.triage.ArticleStory
import me.ash.reader.domain.model.triage.Story
import me.ash.reader.domain.model.triage.TriageParser
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.domain.repository.FeedDao
import me.ash.reader.domain.repository.StoryDao
import me.ash.reader.infrastructure.ai.AiBudgetExceededException
import me.ash.reader.infrastructure.ai.AiBudgetGuard
import me.ash.reader.infrastructure.ai.AiTriageSettings
import me.ash.reader.infrastructure.ai.DecisionOutcome
import me.ash.reader.infrastructure.ai.JevAnswer
import me.ash.reader.infrastructure.ai.OpenRouterDecisionsClient
import me.ash.reader.infrastructure.ai.StructuredChatOutcome
import me.ash.reader.infrastructure.aisummary.AiSummarySecretStore
import me.ash.reader.infrastructure.aisummary.AiSummarySettingsStore
import me.ash.reader.infrastructure.db.AndroidDatabase
import me.ash.reader.infrastructure.di.IODispatcher
import java.net.URI
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Candidate article/story returned by the local shortlist. */
data class DedupeCandidate(
    val article: Article,
    val feedName: String,
    val existingStoryId: Long?,
    val overlapScore: Int,
)

/**
 * T23/T24/T25 (SPEC-TRIAGE-v1) — non-destructive 3-tier Story Dedupe service:
 * 1. Exact canonical URL match across another feed → free merge.
 * 2. Local title-word shortlist (other feeds, ±3 days, ≥2 shared meaningful
 *    words OR ≥1 word ≥6 chars, deduplicated by candidate story, top 3).
 * 3. Jev confirmation (`same >= 0.50` AND `sufficient >= 0.80`) with automatic
 *    structured-JSON chat fallback.
 *
 * NEVER deletes or modifies any `article` row (D13).
 */
@Singleton
class StoryDedupeService @Inject constructor(
    private val database: AndroidDatabase,
    private val articleDao: ArticleDao,
    private val feedDao: FeedDao,
    private val storyDao: StoryDao,
    private val decisionsClient: OpenRouterDecisionsClient,
    private val budgetGuard: AiBudgetGuard,
    private val summarySettingsStore: AiSummarySettingsStore,
    private val secretStore: AiSummarySecretStore,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
) {

    /**
     * Attempts to attach [article] to an existing story (or pair it with a
     * matching standalone article to create a new story). Returns the joined
     * `storyId`, or `null` if standalone.
     */
    suspend fun dedupeArticle(
        article: Article,
        feed: Feed,
        settings: AiTriageSettings,
        nowMs: Long = System.currentTimeMillis(),
    ): Long? =
        withContext(ioDispatcher) {
            if (!settings.dedupeEnabled) return@withContext null
            if (storyDao.getMembership(article.id) != null) return@withContext null

            val pubMs = (article.publishedAt ?: article.date).time
            val windowStart = pubMs - WINDOW_MS
            val windowEnd = pubMs + WINDOW_MS

            val recentOther =
                articleDao.queryRecentFromOtherFeeds(
                    accountId = article.accountId,
                    excludeFeedId = article.feedId,
                    startMs = windowStart,
                    endMs = windowEnd,
                    limit = SHORTLIST_SCAN_LIMIT,
                )
            if (recentOther.isEmpty()) return@withContext null

            // Tier 1: exact canonical URL match (free, zero AI calls).
            val targetUrl = canonicalizeUrl(article.link)
            if (targetUrl.isNotEmpty()) {
                val urlMatch = recentOther.firstOrNull { canonicalizeUrl(it.link) == targetUrl }
                if (urlMatch != null) {
                    return@withContext joinStory(
                        newArticle = article,
                        anchorArticle = urlMatch,
                        matchKind = ArticleStory.MATCH_URL,
                        sameConfidence = null,
                        nowMs = nowMs,
                    )
                }
            }

            // Tier 2: local title-word shortlist (top 3 distinct stories/anchors).
            val feedsById = feedDao.queryAll(article.accountId).associateBy { it.id }
            val memberships =
                storyDao.queryMemberships(recentOther.map { it.id }).associateBy { it.articleId }
            val candidates =
                shortlistCandidates(
                    targetTitle = article.title,
                    others = recentOther,
                    feedNames = feedsById.mapValues { it.value.name },
                    storyIds = memberships.mapValues { it.value.storyId },
                )
            if (candidates.isEmpty()) return@withContext null

            // Tier 3: Jev `same` + `sufficient` confirmation (with chat fallback).
            val summarySettings = summarySettingsStore.snapshot()
            val apiKey = secretStore.getApiKey().orEmpty()
            val tryJev =
                settings.useJevWhenOpenRouter &&
                    OpenRouterDecisionsClient.isOpenRouterBaseUrl(summarySettings.baseUrl)
            val fallbackModel = settings.triageFallbackModel.ifBlank { summarySettings.model }

            val newExcerpt =
                UpdateDetection.plainText(article.fullContent ?: article.rawDescription)
                    .trim()
                    .take(DEDUPE_EXCERPT_CHARS)

            for (cand in candidates) {
                try {
                    budgetGuard.requireWithinBudget(settings.monthlyBudgetUsd, nowMs = nowMs)
                } catch (_: AiBudgetExceededException) {
                    return@withContext null
                }

                // Gather up to 3 articles representing the candidate story.
                val storyArticles =
                    if (cand.existingStoryId != null) {
                        val memberIds =
                            storyDao.queryActiveMemberIds(cand.existingStoryId).take(MAX_STORY_CONTEXT_ITEMS)
                        articleDao.queryArticleWithFeedByIds(memberIds).map { it.article to it.feed.name }
                    } else {
                        listOf(cand.article to cand.feedName)
                    }

                val match =
                    confirmSameStory(
                        article = article,
                        feedName = feed.name,
                        excerpt = newExcerpt,
                        candidateItems = storyArticles,
                        baseUrl = summarySettings.baseUrl,
                        apiKey = apiKey,
                        tryJev = tryJev,
                        fallbackModel = fallbackModel,
                        nowMs = nowMs,
                    )
                if (match != null) {
                    return@withContext joinStory(
                        newArticle = article,
                        anchorArticle = cand.article,
                        matchKind = match.first,
                        sameConfidence = match.second,
                        nowMs = nowMs,
                    )
                }
            }
            null
        }

    /** T25 — non-destructive split restoring an article as its own card. */
    suspend fun splitFromStory(articleId: String) =
        withContext(ioDispatcher) {
            storyDao.setUserSplit(articleId, userSplit = true)
        }

    /** T25 — reverses a split, putting the article back into its story. */
    suspend fun putBackInStory(articleId: String) =
        withContext(ioDispatcher) {
            storyDao.setUserSplit(articleId, userSplit = false)
        }

    private suspend fun joinStory(
        newArticle: Article,
        anchorArticle: Article,
        matchKind: String,
        sameConfidence: Double?,
        nowMs: Long,
    ): Long =
        database.withTransaction {
            val existingAnchor = storyDao.getMembership(anchorArticle.id)
            val storyId =
                if (existingAnchor != null) {
                    storyDao.touchStory(existingAnchor.storyId, nowMs)
                    existingAnchor.storyId
                } else {
                    val createdId =
                        storyDao.insertStory(
                            Story(
                                title = anchorArticle.title,
                                createdAt = (anchorArticle.publishedAt ?: anchorArticle.date).time,
                                updatedAt = nowMs,
                            )
                        )
                    storyDao.upsertArticleStory(
                        ArticleStory(
                            articleId = anchorArticle.id,
                            storyId = createdId,
                            matchKind = ArticleStory.MATCH_SEED,
                            sameConfidence = null,
                            joinedAt = nowMs,
                            userSplit = false,
                        )
                    )
                    createdId
                }
            storyDao.upsertArticleStory(
                ArticleStory(
                    articleId = newArticle.id,
                    storyId = storyId,
                    matchKind = matchKind,
                    sameConfidence = sameConfidence,
                    joinedAt = nowMs,
                    userSplit = false,
                )
            )
            storyId
        }

    private suspend fun confirmSameStory(
        article: Article,
        feedName: String,
        excerpt: String,
        candidateItems: List<Pair<Article, String>>,
        baseUrl: String,
        apiKey: String,
        tryJev: Boolean,
        fallbackModel: String,
        nowMs: Long,
    ): Pair<String, Double>? {
        val state =
            buildJsonObject {
                put(
                    "new_item",
                    buildJsonObject {
                        put("title", article.title)
                        put("source", feedName)
                        put("excerpt", excerpt)
                    },
                )
                put(
                    "story_items",
                    buildJsonArray {
                        candidateItems.forEach { (item, src) ->
                            addJsonObject {
                                put("title", item.title)
                                put("source", src)
                                put(
                                    "excerpt",
                                    UpdateDetection.plainText(item.fullContent ?: item.rawDescription)
                                        .trim()
                                        .take(DEDUPE_EXCERPT_CHARS),
                                )
                            }
                        }
                    },
                )
            }
        val questions =
            buildJsonObject {
                put(
                    "same",
                    buildJsonObject {
                        put("type", "noul")
                        put(
                            "instructions",
                            "Do `new_item` and `story_items` report on the exact same specific news event, release, or announcement?",
                        )
                        put(
                            "criteria",
                            buildJsonObject {
                                put("true", "Yes, they cover the same specific event or announcement")
                                put("false", "No, they are different stories or only loosely related by broad topic")
                            },
                        )
                    },
                )
                put(
                    "sufficient",
                    buildJsonObject {
                        put("type", "noul")
                        put(
                            "instructions",
                            "Is there enough concrete information in both `new_item` and `story_items` to judge confidently (not bare teasers)?",
                        )
                        put(
                            "criteria",
                            buildJsonObject {
                                put("true", "Yes, both sides have enough substance to compare reliably")
                                put("false", "No, at least one side is too vague or short to be sure")
                            },
                        )
                    },
                )
            }

        var authError = false
        if (tryJev) {
            when (
                val outcome =
                    decisionsClient.decide(
                        baseUrl = baseUrl,
                        apiKey = apiKey,
                        state = state,
                        questions = questions,
                    )
            ) {
                is DecisionOutcome.Success -> {
                    budgetGuard.recordCall(
                        id = outcome.id,
                        stage = AiCallLog.STAGE_DEDUPE,
                        articleId = article.id,
                        kind = AiCallLog.KIND_JEV,
                        model = outcome.model,
                        usage = outcome.usage,
                        nowMs = nowMs,
                    )
                    val same = (outcome.answers["same"] as? JevAnswer.Noul)?.probability
                    val sufficient = (outcome.answers["sufficient"] as? JevAnswer.Noul)?.probability
                    if (same != null && sufficient != null) {
                        return if (isConfirmedSameStory(same, sufficient)) {
                            ArticleStory.MATCH_JEV to same
                        } else {
                            null
                        }
                    }
                }
                is DecisionOutcome.Failure -> {
                    authError = outcome.isAuthOrCreditError
                }
            }
        }

        if (!authError && fallbackModel.isNotBlank()) {
            val schema =
                buildJsonObject {
                    put("name", "same_story")
                    put("strict", true)
                    put(
                        "schema",
                        buildJsonObject {
                            put("type", "object")
                            put("additionalProperties", false)
                            put("required", buildJsonArray { add(JsonPrimitive("same")); add(JsonPrimitive("sufficient")) })
                            put(
                                "properties",
                                buildJsonObject {
                                    put("same", buildJsonObject { put("type", "boolean") })
                                    put("sufficient", buildJsonObject { put("type", "boolean") })
                                },
                            )
                        },
                    )
                }
            val storySummaryText =
                candidateItems.joinToString("\n---\n") { (it, src) ->
                    "Source: $src\nTitle: ${it.title}\n${UpdateDetection.plainText(it.fullContent ?: it.rawDescription).trim().take(DEDUPE_EXCERPT_CHARS)}"
                }
            when (
                val chat =
                    decisionsClient.postStructuredChat(
                        baseUrl = baseUrl,
                        apiKey = apiKey,
                        model = fallbackModel,
                        systemPrompt =
                            "Determine if the new item reports the exact same specific news event/announcement as the existing story items. Return JSON only: {\"same\": boolean, \"sufficient\": boolean}.",
                        userMessage = "NEW ITEM:\nSource: $feedName\nTitle: ${article.title}\n$excerpt\n\nEXISTING STORY:\n$storySummaryText",
                        maxTokens = 80,
                        jsonSchema = schema,
                    )
            ) {
                is StructuredChatOutcome.Success -> {
                    budgetGuard.recordCall(
                        id = chat.id.ifBlank { UUID.randomUUID().toString() },
                        stage = AiCallLog.STAGE_DEDUPE,
                        articleId = article.id,
                        kind = AiCallLog.KIND_CHAT,
                        model = chat.model,
                        usage = chat.usage,
                        nowMs = nowMs,
                    )
                    val parsed =
                        try {
                            Json.parseToJsonElement(TriageParser.stripMarkdownFence(chat.content)).jsonObject
                        } catch (_: Exception) {
                            return null
                        }
                    val same = (parsed["same"] as? JsonPrimitive)?.booleanOrNull ?: false
                    val sufficient = (parsed["sufficient"] as? JsonPrimitive)?.booleanOrNull ?: false
                    if (same && sufficient) {
                        return ArticleStory.MATCH_FALLBACK to 1.0
                    }
                }
                is StructuredChatOutcome.Failure -> return null
            }
        }
        return null
    }

    companion object {
        const val SAME_THRESHOLD = 0.50
        const val SUFFICIENT_THRESHOLD = 0.80
        const val DEDUPE_EXCERPT_CHARS = 1_200
        const val MAX_CANDIDATES = 3
        const val MAX_STORY_CONTEXT_ITEMS = 3
        private const val WINDOW_MS = 3L * 86_400_000L
        private const val SHORTLIST_SCAN_LIMIT = 400

        private val TRACKING_PARAM_PREFIXES = listOf("utm_", "fbclid", "gclid", "mc_cid", "mc_eid", "ref")
        private val STOP_WORDS =
            setOf(
                "the", "and", "for", "that", "this", "with", "from", "your", "have", "are", "was",
                "were", "will", "about", "into", "over", "after", "more", "what", "when", "where",
                "which", "their", "there", "been", "being", "than", "then", "they", "them", "how",
                "why", "who", "all", "new", "now", "out", "not", "but", "can", "just", "you", "its",
                "our", "has", "had", "did", "does", "may", "one", "two", "also", "some", "very",
                "der", "die", "das", "und", "mit", "von", "für", "auf", "ein", "eine", "ist", "den",
            )

        /** T24 — Hotaru's verified zero-false-merge threshold (`same >= 0.50 && sufficient >= 0.80`). */
        fun isConfirmedSameStory(same: Double, sufficient: Double): Boolean =
            same >= SAME_THRESHOLD && sufficient >= SUFFICIENT_THRESHOLD

        /** T24 Tier 1 — canonical URL normalization stripping tracking params and fragments. */
        fun canonicalizeUrl(rawUrl: String): String {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return ""
            return try {
                val uri = URI(trimmed)
                val host = uri.host?.lowercase()?.removePrefix("www.") ?: return ""
                val path = (uri.path ?: "").trimEnd('/')
                val keptQuery =
                    uri.rawQuery
                        ?.split('&')
                        ?.filter { param ->
                            val key = param.substringBefore('=').lowercase()
                            key.isNotEmpty() && TRACKING_PARAM_PREFIXES.none { key == it || key.startsWith(it) }
                        }
                        ?.sorted()
                        ?.joinToString("&")
                        ?.takeIf { it.isNotEmpty() }
                buildString {
                    append(host)
                    append(path)
                    if (keptQuery != null) append('?').append(keptQuery)
                }
            } catch (_: Exception) {
                ""
            }
        }

        /** Tokenizes a title into lowercase meaningful words (len >= 3, stop words removed). */
        fun extractTitleTokens(title: String): Set<String> =
            title
                .lowercase()
                .split(Regex("[^\\p{L}\\p{N}]+"))
                .filter { it.length >= 3 && it !in STOP_WORDS }
                .toSet()

        /**
         * T24 Tier 2 — shortlists up to [MAX_CANDIDATES] distinct candidate
         * stories sharing >=2 meaningful title words OR >=1 entity word (>=6 chars).
         */
        fun shortlistCandidates(
            targetTitle: String,
            others: List<Article>,
            feedNames: Map<String, String>,
            storyIds: Map<String, Long>,
        ): List<DedupeCandidate> {
            val targetTokens = extractTitleTokens(targetTitle)
            if (targetTokens.isEmpty()) return emptyList()

            val scored = mutableListOf<DedupeCandidate>()
            for (other in others) {
                val otherTokens = extractTitleTokens(other.title)
                val shared = targetTokens.intersect(otherTokens)
                val qualifies = shared.size >= 2 || shared.any { it.length >= 6 }
                if (!qualifies) continue
                val score = shared.sumOf { if (it.length >= 6) 3 else 1 }
                scored +=
                    DedupeCandidate(
                        article = other,
                        feedName = feedNames[other.feedId].orEmpty(),
                        existingStoryId = storyIds[other.id],
                        overlapScore = score,
                    )
            }

            // Deduplicate by storyId (keep best match per story), then top 3.
            val seenStories = HashSet<Long>()
            return scored
                .sortedWith(
                    compareByDescending<DedupeCandidate> { it.overlapScore }
                        .thenByDescending { (it.article.publishedAt ?: it.article.date).time }
                )
                .filter { cand ->
                    val sid = cand.existingStoryId
                    sid == null || seenStories.add(sid)
                }
                .take(MAX_CANDIDATES)
        }
    }
}
