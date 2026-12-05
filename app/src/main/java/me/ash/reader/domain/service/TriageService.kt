package me.ash.reader.domain.service

import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import me.ash.reader.domain.model.article.Article
import me.ash.reader.domain.model.article.UpdateDetection
import me.ash.reader.domain.model.feed.Feed
import me.ash.reader.domain.model.query.QueryMatcher
import me.ash.reader.domain.model.query.SearchQuery
import me.ash.reader.domain.model.rule.ActionRule
import me.ash.reader.domain.model.triage.AiCallLog
import me.ash.reader.domain.model.triage.ArticleCheckAnswer
import me.ash.reader.domain.model.triage.ArticleTriage
import me.ash.reader.domain.model.triage.GatePolicy
import me.ash.reader.domain.model.triage.ParsedTriage
import me.ash.reader.domain.model.triage.TasteExample
import me.ash.reader.domain.model.triage.TriageInput
import me.ash.reader.domain.model.triage.TriageParser
import me.ash.reader.domain.model.triage.TriagePrompts
import me.ash.reader.domain.model.triage.UserCheck
import me.ash.reader.domain.repository.ActionRuleDao
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.domain.repository.ArticleTriageDao
import me.ash.reader.domain.repository.FeedDao
import me.ash.reader.domain.repository.GroupDao
import me.ash.reader.domain.repository.UserCheckDao
import me.ash.reader.infrastructure.ai.AiBudgetExceededException
import me.ash.reader.infrastructure.ai.AiBudgetGuard
import me.ash.reader.infrastructure.ai.AiCallUsage
import me.ash.reader.infrastructure.ai.AiTriageSettings
import me.ash.reader.infrastructure.ai.AiTriageSettingsStore
import me.ash.reader.infrastructure.ai.DecisionOutcome
import me.ash.reader.infrastructure.ai.OpenRouterDecisionsClient
import me.ash.reader.infrastructure.ai.StructuredChatOutcome
import me.ash.reader.infrastructure.aisummary.AiSummarySecretStore
import me.ash.reader.infrastructure.aisummary.AiSummarySettingsStore
import me.ash.reader.infrastructure.db.AndroidDatabase
import me.ash.reader.infrastructure.di.IODispatcher
import timber.log.Timber
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Outcome of a single triage execution. */
sealed interface TriageOutcome {
    data class Done(val triage: ArticleTriage) : TriageOutcome
    data class Skipped(val reason: String) : TriageOutcome
    data class Failed(val message: String, val isAuthOrCreditError: Boolean = false) : TriageOutcome
}

/** Summary of one background batch run in [TriageWorker]. */
data class TriageBatchSummary(
    val processed: Int,
    val succeeded: Int,
    val skipped: Int,
    val failed: Int,
    val hitBudget: Boolean,
    val hasMoreLikely: Boolean,
)

/**
 * T7/T8/T9/T12 (SPEC-TRIAGE-v1) — orchestrates Jev-primary + chat-fallback
 * article triage (Gate + Signal/Facts/Hype + Wave T5 Checks), respecting
 * monthly budget, free `<50`-char rule, `feed.alwaysShow`, mute exclusions,
 * and transactional persistence.
 */
@Singleton
class TriageService @Inject constructor(
    private val database: AndroidDatabase,
    private val articleDao: ArticleDao,
    private val feedDao: FeedDao,
    private val groupDao: GroupDao,
    private val actionRuleDao: ActionRuleDao,
    private val articleTriageDao: ArticleTriageDao,
    private val userCheckDao: UserCheckDao,
    private val decisionsClient: OpenRouterDecisionsClient,
    private val budgetGuard: AiBudgetGuard,
    private val summarySettingsStore: AiSummarySettingsStore,
    private val secretStore: AiSummarySecretStore,
    private val triageSettingsStore: AiTriageSettingsStore,
    private val tasteService: TasteService,
    private val storyDedupeService: StoryDedupeService,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
) {

    /**
     * Drains up to [GatePolicy.BATCH_CAP] eligible unread articles for
     * [accountId] under `Semaphore(3)` concurrency.
     */
    suspend fun triagePendingBatch(
        accountId: Int,
        nowMs: Long = System.currentTimeMillis(),
        sinceOverrideMs: Long? = null,
    ): TriageBatchSummary =
        withContext(ioDispatcher) {
            val triageSettings = triageSettingsStore.snapshot()
            if (!triageSettings.triageEnabled) {
                return@withContext TriageBatchSummary(0, 0, 0, 0, hitBudget = false, hasMoreLikely = false)
            }
            val defaultSince =
                if (triageSettings.triageEnabledSince > 0L) {
                    kotlin.math.max(0L, triageSettings.triageEnabledSince - RSS_PUBDATE_GRACE_MS)
                } else {
                    0L
                }
            val enabledSince = sinceOverrideMs ?: defaultSince
            val eligibleIds =
                articleTriageDao.queryEligibleIdsForTriage(
                    accountId = accountId,
                    enabledSinceMs = enabledSince,
                    nowMs = nowMs,
                    maxRetries = GatePolicy.MAX_RETRIES,
                    limit = GatePolicy.BATCH_CAP,
                )
            if (eligibleIds.isEmpty()) {
                return@withContext TriageBatchSummary(0, 0, 0, 0, hitBudget = false, hasMoreLikely = false)
            }

            val summarySettings = summarySettingsStore.snapshot()
            val apiKey = secretStore.getApiKey().orEmpty()
            val allFeeds = feedDao.queryAll(accountId)
            val feedsById = allFeeds.associateBy { it.id }
            val groups = groupDao.queryAll(accountId)
            val groupsById = groups.associateBy { it.id }
            val interests =
                GatePolicy.resolveInterests(
                    configuredInterests = triageSettings.parsedInterests(),
                    groupNames = groups.map { it.name },
                    feedTagsCsvList = allFeeds.map { it.tags },
                )
            val muteRules = loadResolvedMutes(allFeeds, groups)
            val checks = userCheckDao.queryEnabledChecks()
            val tasteExamples = tasteService.buildTasteExamples(nowMs)

            val articlesById =
                articleDao.queryArticleWithFeedByIds(eligibleIds).associateBy { it.article.id }
            val existingTriages =
                articleTriageDao.queryByArticleIds(eligibleIds).associateBy { it.articleId }

            val semaphore = Semaphore(CONCURRENCY)
            var hitBudget = false

            val results =
                coroutineScope {
                    eligibleIds.map { id ->
                        async {
                            semaphore.withPermit {
                                val awf = articlesById[id]
                                    ?: return@withPermit id to TriageOutcome.Skipped("missing")
                                val feed = feedsById[awf.article.feedId] ?: awf.feed
                                if (isMutedByRule(awf.article, feed, groupsById[feed.groupId]?.name, muteRules)) {
                                    val row =
                                        ArticleTriage(
                                            articleId = id,
                                            status = ArticleTriage.STATUS_SKIPPED,
                                            gateReason = ArticleTriage.REASON_MUTED,
                                            triagedAt = nowMs,
                                        )
                                    articleTriageDao.upsert(row)
                                    return@withPermit id to TriageOutcome.Skipped(ArticleTriage.REASON_MUTED)
                                }
                                val priorRetries = existingTriages[id]?.retryCount ?: 0
                                val outcome =
                                    triageOneInternal(
                                        article = awf.article,
                                        feed = feed,
                                        baseUrl = summarySettings.baseUrl,
                                        apiKey = apiKey,
                                        summaryModel = summarySettings.model,
                                        triageSettings = triageSettings,
                                        interests = interests,
                                        tasteExamples = tasteExamples,
                                        checks = checks,
                                        priorRetryCount = priorRetries,
                                        nowMs = nowMs,
                                    )
                                if (outcome is TriageOutcome.Skipped && outcome.reason == ArticleTriage.REASON_BUDGET) {
                                    hitBudget = true
                                }
                                id to outcome
                            }
                        }
                    }.awaitAll()
                }

            // Sequential oldest-first Wave T6 dedupe stage for articles that passed.
            if (triageSettings.dedupeEnabled && !hitBudget) {
                for ((id, outcome) in results) {
                    if (outcome !is TriageOutcome.Done) continue
                    val awf = articlesById[id] ?: continue
                    val feed = feedsById[awf.article.feedId] ?: awf.feed
                    val filtered =
                        GatePolicy.isFiltered(
                            triage = outcome.triage,
                            feedAlwaysShow = feed.alwaysShow,
                            gateActive = triageSettings.gateEnabled,
                            threshold = triageSettings.gateThreshold,
                        )
                    if (!filtered) {
                        try {
                            storyDedupeService.dedupeArticle(awf.article, feed, triageSettings, nowMs)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Timber.tag(TAG).w(e, "story dedupe failed for %s", id)
                        }
                    }
                }
            }

            val succeeded = results.count { it.second is TriageOutcome.Done }
            val skipped = results.count { it.second is TriageOutcome.Skipped }
            val failed = results.count { it.second is TriageOutcome.Failed }
            val hasMoreLikely = !hitBudget && eligibleIds.size >= GatePolicy.BATCH_CAP && succeeded > 0
            TriageBatchSummary(
                processed = results.size,
                succeeded = succeeded,
                skipped = skipped,
                failed = failed,
                hitBudget = hitBudget,
                hasMoreLikely = hasMoreLikely,
            )
        }

    /**
     * T12 (SPEC-TRIAGE-v1) — explicit foreground re-score of a single article
     * with fresh interests, taste examples, and enabled checks.
     */
    suspend fun rescoreArticle(
        articleId: String,
        nowMs: Long = System.currentTimeMillis(),
    ): TriageOutcome =
        withContext(ioDispatcher) {
            val awf = articleDao.queryById(articleId)
                ?: return@withContext TriageOutcome.Failed("Article not found")
            val summarySettings = summarySettingsStore.snapshot()
            val triageSettings = triageSettingsStore.snapshot()
            val apiKey = secretStore.getApiKey().orEmpty()
            val allFeeds = feedDao.queryAll(awf.article.accountId)
            val groups = groupDao.queryAll(awf.article.accountId)
            val interests =
                GatePolicy.resolveInterests(
                    configuredInterests = triageSettings.parsedInterests(),
                    groupNames = groups.map { it.name },
                    feedTagsCsvList = allFeeds.map { it.tags },
                )
            val checks = userCheckDao.queryEnabledChecks()
            val tasteExamples = tasteService.buildTasteExamples(nowMs)
            triageOneInternal(
                article = awf.article,
                feed = awf.feed,
                baseUrl = summarySettings.baseUrl,
                apiKey = apiKey,
                summaryModel = summarySettings.model,
                triageSettings = triageSettings,
                interests = interests,
                tasteExamples = tasteExamples,
                checks = checks,
                priorRetryCount = 0,
                nowMs = nowMs,
            )
        }

    internal suspend fun triageOneInternal(
        article: Article,
        feed: Feed,
        baseUrl: String,
        apiKey: String,
        summaryModel: String,
        triageSettings: AiTriageSettings,
        interests: List<String>,
        tasteExamples: List<TasteExample>,
        checks: List<UserCheck>,
        priorRetryCount: Int,
        nowMs: Long,
    ): TriageOutcome {
        val rawHtml = article.fullContent ?: article.rawDescription
        val plainText = UpdateDetection.plainText(rawHtml).trim()

        // T8 Rule 1: free < 50-char code rule (no API call).
        if (plainText.length < TriagePrompts.MIN_GATE_TEXT_CHARS) {
            val row =
                ArticleTriage(
                    articleId = article.id,
                    status = ArticleTriage.STATUS_DONE,
                    gateReason =
                        if (feed.alwaysShow) ArticleTriage.REASON_ALWAYS_SHOW
                        else ArticleTriage.REASON_EMPTY,
                    worth = null,
                    signal = null,
                    facts = null,
                    hype = null,
                    model = null,
                    engine = null,
                    triagedAt = nowMs,
                    retryCount = 0,
                    nextRetryAt = null,
                    errorMessage = null,
                )
            articleTriageDao.upsert(row)
            return TriageOutcome.Done(row)
        }

        // T4: hard monthly budget gate BEFORE any network call.
        try {
            budgetGuard.requireWithinBudget(triageSettings.monthlyBudgetUsd, nowMs = nowMs)
        } catch (_: AiBudgetExceededException) {
            val skipped =
                ArticleTriage(
                    articleId = article.id,
                    status = ArticleTriage.STATUS_SKIPPED,
                    gateReason = ArticleTriage.REASON_BUDGET,
                    triagedAt = nowMs,
                )
            articleTriageDao.upsert(skipped)
            return TriageOutcome.Skipped(ArticleTriage.REASON_BUDGET)
        }

        val input =
            TriageInput(
                title = article.title,
                source = feed.name,
                publishedAtMs = (article.publishedAt ?: article.date).time,
                excerpt = plainText.take(TriagePrompts.GATE_TEXT_CHARS),
                interests = interests,
                tasteExamples = tasteExamples,
                checks = checks,
            )

        val fallbackModel = triageSettings.triageFallbackModel.ifBlank { summaryModel }
        val tryJev =
            triageSettings.useJevWhenOpenRouter && OpenRouterDecisionsClient.isOpenRouterBaseUrl(baseUrl)

        var parsed: ParsedTriage? = null
        var callId = ""
        var callKind = AiCallLog.KIND_JEV
        var callUsage = AiCallUsage()
        var lastError = "AI triage failed"
        var authOrCreditError = false

        if (tryJev) {
            when (
                val jevOutcome =
                    decisionsClient.decide(
                        baseUrl = baseUrl,
                        apiKey = apiKey,
                        state = TriagePrompts.buildJevState(input),
                        questions = TriagePrompts.buildJevQuestions(checks),
                    )
            ) {
                is DecisionOutcome.Success -> {
                    callId = jevOutcome.id
                    callKind = AiCallLog.KIND_JEV
                    callUsage = jevOutcome.usage
                    try {
                        parsed = TriageParser.parseJev(jevOutcome.model, jevOutcome.answers, checks)
                    } catch (e: Exception) {
                        // Record the paid Jev call even if answer was incomplete, then try fallback.
                        budgetGuard.recordCall(
                            id = jevOutcome.id,
                            stage = AiCallLog.STAGE_TRIAGE,
                            articleId = article.id,
                            kind = AiCallLog.KIND_JEV,
                            model = jevOutcome.model,
                            usage = jevOutcome.usage,
                            nowMs = nowMs,
                        )
                        lastError = e.message ?: "Incomplete Jev response"
                        Timber.tag(TAG).w("Jev incomplete for %s: %s", article.id, lastError)
                    }
                }
                is DecisionOutcome.Failure -> {
                    lastError = jevOutcome.message
                    authOrCreditError = jevOutcome.isAuthOrCreditError
                    if (!authOrCreditError) {
                        Timber.tag(TAG).w("Jev failed for %s (%s); trying fallback", article.id, lastError)
                    }
                }
            }
        }

        // T2: automatic structured-JSON chat fallback (skipped on 401/402 auth/credit errors).
        if (parsed == null && !authOrCreditError && fallbackModel.isNotBlank()) {
            val prompt = TriagePrompts.buildChatFallbackPrompt(input)
            when (
                val chatOutcome =
                    decisionsClient.postStructuredChat(
                        baseUrl = baseUrl,
                        apiKey = apiKey,
                        model = fallbackModel,
                        systemPrompt = prompt.systemPrompt,
                        userMessage = prompt.userMessage,
                        maxTokens = prompt.maxTokens,
                        jsonSchema = prompt.jsonSchema,
                    )
            ) {
                is StructuredChatOutcome.Success -> {
                    callId = chatOutcome.id
                    callKind = AiCallLog.KIND_CHAT
                    callUsage = chatOutcome.usage
                    try {
                        parsed = TriageParser.parseChatFallback(chatOutcome.model, chatOutcome.content, checks)
                    } catch (e: Exception) {
                        budgetGuard.recordCall(
                            id = chatOutcome.id,
                            stage = AiCallLog.STAGE_TRIAGE,
                            articleId = article.id,
                            kind = AiCallLog.KIND_CHAT,
                            model = chatOutcome.model,
                            usage = chatOutcome.usage,
                            nowMs = nowMs,
                        )
                        lastError = e.message ?: "Invalid fallback JSON"
                    }
                }
                is StructuredChatOutcome.Failure -> {
                    lastError = chatOutcome.message
                    authOrCreditError = chatOutcome.isAuthOrCreditError
                }
            }
        }

        val finalTriage = parsed
        if (finalTriage == null) {
            val nextRetry = priorRetryCount + 1
            val failedRow =
                ArticleTriage(
                    articleId = article.id,
                    status = ArticleTriage.STATUS_FAILED,
                    gateReason = null,
                    triagedAt = nowMs,
                    retryCount = nextRetry,
                    nextRetryAt =
                        if (nextRetry < GatePolicy.MAX_RETRIES) {
                            nowMs + GatePolicy.retryBackoffMs(nextRetry)
                        } else {
                            null
                        },
                    errorMessage = lastError.take(240),
                )
            articleTriageDao.upsert(failedRow)
            return TriageOutcome.Failed(lastError, isAuthOrCreditError = authOrCreditError)
        }

        val triageRow =
            ArticleTriage(
                articleId = article.id,
                status = ArticleTriage.STATUS_DONE,
                gateReason =
                    if (feed.alwaysShow) ArticleTriage.REASON_ALWAYS_SHOW
                    else ArticleTriage.REASON_WORTH,
                worth = finalTriage.worth,
                signal = finalTriage.signal,
                facts = finalTriage.facts,
                hype = finalTriage.hype,
                model = finalTriage.model,
                engine = finalTriage.engine,
                triagedAt = nowMs,
                retryCount = 0,
                nextRetryAt = null,
                errorMessage = null,
            )
        val checkEntities =
            finalTriage.checks.map { ans ->
                ArticleCheckAnswer(
                    articleId = article.id,
                    checkId = ans.checkId,
                    applies = ans.applies,
                    value = ans.value,
                    choiceIndex = ans.choiceIndex,
                    questionFingerprint = ans.questionFingerprint,
                    model = finalTriage.model,
                    checkedAt = nowMs,
                )
            }

        // Atomic write: triage row + check answers + cost ledger in ONE Room transaction (T9).
        database.withTransaction {
            articleTriageDao.upsert(triageRow)
            if (checkEntities.isNotEmpty()) {
                userCheckDao.upsertAnswers(checkEntities)
            }
            budgetGuard.recordCall(
                id = callId.ifBlank { UUID.randomUUID().toString() },
                stage = AiCallLog.STAGE_TRIAGE,
                articleId = article.id,
                kind = callKind,
                model = finalTriage.model,
                usage = callUsage,
                nowMs = nowMs,
            )
        }
        return TriageOutcome.Done(triageRow)
    }

    private suspend fun loadResolvedMutes(
        allFeeds: List<Feed>,
        groups: List<me.ash.reader.domain.model.group.Group>,
    ): List<Pair<SearchQuery, Set<String>>> {
        val mutes = actionRuleDao.queryByType(ActionRule.TYPE_MUTE)
        if (mutes.isEmpty()) return emptyList()
        val scoped =
            allFeeds.map { QueryMatcher.ScopedFeed(id = it.id, groupId = it.groupId, tags = it.tags) }
        return mutes.mapNotNull { rule ->
            val q = SearchQuery.parse(rule.query)
            if (q.terms.isEmpty() && q.tag == null) return@mapNotNull null
            val scope =
                QueryMatcher.resolveScope(
                    allFeeds = rule.allFeeds,
                    feedIds = rule.feedIds.split(',').filter { it.isNotEmpty() },
                    groupIds = rule.groupIds.split(',').filter { it.isNotEmpty() },
                    feeds = scoped,
                    groups = groups,
                )
            if (scope.isEmpty()) null else q to scope
        }
    }

    private fun isMutedByRule(
        article: Article,
        feed: Feed,
        groupName: String?,
        mutes: List<Pair<SearchQuery, Set<String>>>,
    ): Boolean {
        if (mutes.isEmpty()) return false
        val tags = feed.tags.split(',').filter { it.isNotEmpty() }
        val fields =
            QueryMatcher.Fields(
                title = article.title,
                shortDescription = article.shortDescription,
                rawDescription = article.rawDescription,
                fullContent = article.fullContent,
            )
        return mutes.any { (query, feedScope) ->
            feed.id in feedScope &&
                QueryMatcher.matches(
                    query = query,
                    fields = fields,
                    feedTags = tags,
                    groupName = groupName,
                )
        }
    }

    companion object {
        private const val TAG = "RLog"
        private const val CONCURRENCY = 3
        const val RSS_PUBDATE_GRACE_MS = 24L * 3_600_000L
    }
}
