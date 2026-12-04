package me.ash.reader.domain.service

import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.ash.reader.domain.model.article.UpdateDetection
import me.ash.reader.domain.model.triage.AiCallLog
import me.ash.reader.domain.model.triage.ParsedCheckAnswer
import me.ash.reader.domain.model.triage.TriageInput
import me.ash.reader.domain.model.triage.TriageParser
import me.ash.reader.domain.model.triage.TriagePrompts
import me.ash.reader.domain.model.triage.UserCheck
import me.ash.reader.domain.repository.AiCallLogDao
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.domain.repository.ArticleTriageDao
import me.ash.reader.domain.repository.FeedDao
import me.ash.reader.domain.repository.UserCheckDao
import me.ash.reader.infrastructure.ai.AiBudgetExceededException
import me.ash.reader.infrastructure.ai.AiBudgetGuard
import me.ash.reader.infrastructure.ai.AiTriageSettingsStore
import me.ash.reader.infrastructure.ai.DecisionOutcome
import me.ash.reader.infrastructure.ai.OpenRouterDecisionsClient
import me.ash.reader.infrastructure.ai.StructuredChatOutcome
import me.ash.reader.infrastructure.aisummary.AiSummarySecretStore
import me.ash.reader.infrastructure.aisummary.AiSummarySettingsStore
import me.ash.reader.infrastructure.db.AndroidDatabase
import me.ash.reader.infrastructure.di.IODispatcher
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/** One row returned by the unsaved 10-article Check Preview (T22). */
data class CheckPreviewItem(
    val articleId: String,
    val title: String,
    val feedName: String,
    val answerLabel: String,
    val applies: Boolean,
)

sealed interface CheckPreviewOutcome {
    data class Success(
        val items: List<CheckPreviewItem>,
        val model: String,
        val totalCostUsd: Double,
    ) : CheckPreviewOutcome

    data class Failure(val message: String) : CheckPreviewOutcome
}

/**
 * T20/T21/T22 (SPEC-TRIAGE-v1) — CRUD, question fingerprinting, starter
 * templates, and unsaved 10-article live preview for Custom User Checks.
 */
@Singleton
class UserCheckService @Inject constructor(
    private val database: AndroidDatabase,
    private val userCheckDao: UserCheckDao,
    private val aiCallLogDao: AiCallLogDao,
    private val articleDao: ArticleDao,
    private val feedDao: FeedDao,
    private val articleTriageDao: ArticleTriageDao,
    private val decisionsClient: OpenRouterDecisionsClient,
    private val budgetGuard: AiBudgetGuard,
    private val summarySettingsStore: AiSummarySettingsStore,
    private val secretStore: AiSummarySecretStore,
    private val triageSettingsStore: AiTriageSettingsStore,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
) {

    /** Creates a new check (enforcing [UserCheck.MAX_CHECKS] = 10). */
    suspend fun createCheck(
        name: String,
        iconKey: String,
        kind: String,
        question: String,
        lowLabel: String? = null,
        highLabel: String? = null,
        levels: Int? = null,
        options: List<String> = emptyList(),
        colorScheme: String = UserCheck.COLOR_HIGH_GOOD,
        nowMs: Long = System.currentTimeMillis(),
    ): Result<UserCheck> =
        withContext(ioDispatcher) {
            val count = userCheckDao.countChecks()
            if (count >= UserCheck.MAX_CHECKS) {
                return@withContext Result.failure(
                    IllegalStateException("Maximum of ${UserCheck.MAX_CHECKS} checks reached")
                )
            }
            val optionsJson =
                if (kind == UserCheck.KIND_CHOICE) encodeOptions(options) else null
            val normLevels = if (kind == UserCheck.KIND_SCALE) (levels ?: 5).coerceIn(2, 10) else null
            val cleanName = name.trim().take(32)
            val cleanQuestion = question.trim().take(200)
            if (cleanName.isEmpty() || cleanQuestion.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("Name and question are required"))
            }
            if (kind == UserCheck.KIND_CHOICE && options.size !in 2..8) {
                return@withContext Result.failure(IllegalArgumentException("Choice checks require 2 to 8 options"))
            }
            val fp = computeFingerprint(kind, cleanQuestion, lowLabel, highLabel, normLevels, optionsJson)
            val entity =
                UserCheck(
                    name = cleanName,
                    iconKey = iconKey.ifBlank { "label" },
                    kind = kind,
                    question = cleanQuestion,
                    lowLabel = lowLabel?.trim()?.ifEmpty { null },
                    highLabel = highLabel?.trim()?.ifEmpty { null },
                    levels = normLevels,
                    optionsJson = optionsJson,
                    colorScheme = colorScheme,
                    enabled = true,
                    position = count,
                    fingerprint = fp,
                    createdAt = nowMs,
                )
            val id = userCheckDao.insertCheck(entity)
            Result.success(entity.copy(id = id))
        }

    /**
     * T21 — updates an existing check. Cosmetic edits keep stored answers;
     * semantic edits (changed [UserCheck.fingerprint]) delete stale answers
     * inside the same transaction.
     */
    suspend fun updateCheck(updated: UserCheck): Result<UserCheck> =
        withContext(ioDispatcher) {
            val existing = userCheckDao.getCheckById(updated.id)
                ?: return@withContext Result.failure(IllegalArgumentException("Check not found"))
            val nextFp =
                computeFingerprint(
                    kind = updated.kind,
                    question = updated.question.trim(),
                    lowLabel = updated.lowLabel?.trim()?.ifEmpty { null },
                    highLabel = updated.highLabel?.trim()?.ifEmpty { null },
                    levels = if (updated.kind == UserCheck.KIND_SCALE) (updated.levels ?: 5).coerceIn(2, 10) else null,
                    optionsJson = updated.optionsJson,
                )
            val finalEntity = updated.copy(fingerprint = nextFp)
            database.withTransaction {
                userCheckDao.updateCheck(finalEntity)
                if (existing.fingerprint != nextFp) {
                    userCheckDao.deleteAnswersForCheck(existing.id)
                }
            }
            Result.success(finalEntity)
        }

    suspend fun toggleEnabled(checkId: Long, enabled: Boolean) =
        withContext(ioDispatcher) {
            val existing = userCheckDao.getCheckById(checkId) ?: return@withContext
            userCheckDao.updateCheck(existing.copy(enabled = enabled))
        }

    suspend fun deleteCheck(checkId: Long) =
        withContext(ioDispatcher) {
            userCheckDao.deleteCheckById(checkId)
        }

    /**
     * T22 — unsaved live preview of [draft] on the 10 newest articles in
     * [accountId]. Capped at 50 preview runs in 24 h and gated by
     * [AiBudgetGuard]. Writes NOTHING to `article_check_answer`.
     */
    suspend fun previewDraft(
        draft: UserCheck,
        accountId: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): CheckPreviewOutcome =
        withContext(ioDispatcher) {
            val triageSettings = triageSettingsStore.snapshot()
            val summarySettings = summarySettingsStore.snapshot()
            val apiKey = secretStore.getApiKey().orEmpty()

            val recentPreviewCalls =
                aiCallLogDao.countCallsForStageSince(
                    stage = AiCallLog.STAGE_CHECK_PREVIEW,
                    sinceMs = nowMs - 86_400_000L,
                )
            if (recentPreviewCalls >= MAX_PREVIEW_CALLS_24H) {
                return@withContext CheckPreviewOutcome.Failure(
                    "Preview limit reached (50 previews in 24 hours)"
                )
            }

            try {
                budgetGuard.requireWithinBudget(triageSettings.monthlyBudgetUsd, nowMs = nowMs)
            } catch (e: AiBudgetExceededException) {
                return@withContext CheckPreviewOutcome.Failure(e.message ?: "Monthly AI budget reached")
            }

            val feeds = feedDao.queryAll(accountId).associateBy { it.id }
            val recentArticles = articleDao.queryRecentForCheckPreview(accountId, PREVIEW_ITEM_COUNT)
            if (recentArticles.isEmpty()) {
                return@withContext CheckPreviewOutcome.Failure("No recent articles available to preview")
            }

            val tryJev =
                triageSettings.useJevWhenOpenRouter &&
                    OpenRouterDecisionsClient.isOpenRouterBaseUrl(summarySettings.baseUrl)
            val fallbackModel = triageSettings.triageFallbackModel.ifBlank { summarySettings.model }

            val results = mutableListOf<CheckPreviewItem>()
            var totalCost = 0.0
            var usedModel = ""

            for (article in recentArticles) {
                if (!budgetGuard.isWithinBudget(triageSettings.monthlyBudgetUsd, nowMs = nowMs)) break
                val feedName = feeds[article.feedId]?.name.orEmpty()
                val text = UpdateDetection.plainText(article.fullContent ?: article.rawDescription).trim()
                if (text.length < TriagePrompts.MIN_GATE_TEXT_CHARS) continue

                val input =
                    TriageInput(
                        title = article.title,
                        source = feedName,
                        publishedAtMs = (article.publishedAt ?: article.date).time,
                        excerpt = text.take(TriagePrompts.GATE_TEXT_CHARS),
                        interests = emptyList(),
                        checks = listOf(draft),
                    )
                var parsedAnswer: ParsedCheckAnswer? = null
                if (tryJev) {
                    val questions = buildCheckOnlyJevQuestions(draft)
                    when (
                        val outcome =
                            decisionsClient.decide(
                                baseUrl = summarySettings.baseUrl,
                                apiKey = apiKey,
                                state = TriagePrompts.buildJevState(input),
                                questions = questions,
                            )
                    ) {
                        is DecisionOutcome.Success -> {
                            usedModel = outcome.model
                            totalCost += outcome.usage.costUsd
                            budgetGuard.recordCall(
                                id = outcome.id,
                                stage = AiCallLog.STAGE_CHECK_PREVIEW,
                                articleId = article.id,
                                kind = AiCallLog.KIND_JEV,
                                model = outcome.model,
                                usage = outcome.usage,
                                nowMs = nowMs,
                            )
                            parsedAnswer = TriageParser.parseChecksFromJev(listOf(draft), outcome.answers).firstOrNull()
                        }
                        is DecisionOutcome.Failure -> {
                            if (outcome.isAuthOrCreditError) {
                                return@withContext CheckPreviewOutcome.Failure(outcome.message)
                            }
                        }
                    }
                }
                if (parsedAnswer == null && fallbackModel.isNotBlank()) {
                    val prompt = TriagePrompts.buildChatFallbackPrompt(input)
                    when (
                        val chat =
                            decisionsClient.postStructuredChat(
                                baseUrl = summarySettings.baseUrl,
                                apiKey = apiKey,
                                model = fallbackModel,
                                systemPrompt = prompt.systemPrompt,
                                userMessage = prompt.userMessage,
                                maxTokens = prompt.maxTokens,
                                jsonSchema = prompt.jsonSchema,
                            )
                    ) {
                        is StructuredChatOutcome.Success -> {
                            usedModel = chat.model
                            totalCost += chat.usage.costUsd
                            budgetGuard.recordCall(
                                id = chat.id.ifBlank { UUID.randomUUID().toString() },
                                stage = AiCallLog.STAGE_CHECK_PREVIEW,
                                articleId = article.id,
                                kind = AiCallLog.KIND_CHAT,
                                model = chat.model,
                                usage = chat.usage,
                                nowMs = nowMs,
                            )
                            parsedAnswer =
                                try {
                                    TriageParser.parseChatFallback(chat.model, chat.content, listOf(draft))
                                        .checks
                                        .firstOrNull()
                                } catch (_: Exception) {
                                    null
                                }
                        }
                        is StructuredChatOutcome.Failure -> {
                            if (chat.isAuthOrCreditError) {
                                return@withContext CheckPreviewOutcome.Failure(chat.message)
                            }
                        }
                    }
                }

                val ans = parsedAnswer
                val applies = ans != null && (ans.applies == null || ans.applies >= UserCheck.APPLIES_THRESHOLD)
                results +=
                    CheckPreviewItem(
                        articleId = article.id,
                        title = article.title,
                        feedName = feedName,
                        answerLabel = if (ans != null && applies) formatAnswerLabel(draft, ans) else "Doesn't apply",
                        applies = applies,
                    )
            }

            if (results.isEmpty()) {
                CheckPreviewOutcome.Failure("No articles could be previewed with the current AI configuration")
            } else {
                CheckPreviewOutcome.Success(
                    items = results,
                    model = usedModel.ifBlank { OpenRouterDecisionsClient.JEV_MODEL },
                    totalCostUsd = totalCost,
                )
            }
        }

    private fun buildCheckOnlyJevQuestions(draft: UserCheck) =
        buildJsonObject {
            val all = TriagePrompts.buildJevQuestions(listOf(draft))
            all["check_1_applies"]?.let { put("check_1_applies", it) }
            all["check_1"]?.let { put("check_1", it) }
        }

    companion object {
        const val PREVIEW_ITEM_COUNT = 10
        const val MAX_PREVIEW_CALLS_24H = 500 // 50 runs × up to 10 items

        /** T21 — deterministic SHA-256 fingerprint of a check's semantic fields. */
        fun computeFingerprint(
            kind: String,
            question: String,
            lowLabel: String?,
            highLabel: String?,
            levels: Int?,
            optionsJson: String?,
        ): String {
            val payload =
                listOf(
                    kind.trim(),
                    question.trim(),
                    lowLabel?.trim().orEmpty(),
                    highLabel?.trim().orEmpty(),
                    levels?.toString().orEmpty(),
                    optionsJson?.trim().orEmpty(),
                ).joinToString("|")
            val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }.take(16)
        }

        fun encodeOptions(options: List<String>): String =
            buildJsonArray {
                options.map { it.trim() }.filter { it.isNotEmpty() }.forEach { add(it) }
            }.toString()

        /** T20 — four curated starter templates matching Hotaru. */
        fun starterTemplates(nowMs: Long = 0L): List<UserCheck> =
            listOf(
                UserCheck(
                    name = "Sponsored",
                    iconKey = "campaign",
                    kind = UserCheck.KIND_YESNO,
                    question = "Is this a sponsored post, paid promotion, or native advertisement?",
                    lowLabel = "Editorial",
                    highLabel = "Sponsored",
                    colorScheme = UserCheck.COLOR_LOW_GOOD,
                    fingerprint =
                        computeFingerprint(
                            UserCheck.KIND_YESNO,
                            "Is this a sponsored post, paid promotion, or native advertisement?",
                            "Editorial",
                            "Sponsored",
                            null,
                            null,
                        ),
                    createdAt = nowMs,
                ),
                UserCheck(
                    name = "Depth",
                    iconKey = "menu_book",
                    kind = UserCheck.KIND_SCALE,
                    question = "How deep and well-reasoned is the analysis?",
                    lowLabel = "Surface",
                    highLabel = "Deep",
                    levels = 5,
                    colorScheme = UserCheck.COLOR_HIGH_GOOD,
                    fingerprint =
                        computeFingerprint(
                            UserCheck.KIND_SCALE,
                            "How deep and well-reasoned is the analysis?",
                            "Surface",
                            "Deep",
                            5,
                            null,
                        ),
                    createdAt = nowMs,
                ),
                UserCheck(
                    name = "AI Stance",
                    iconKey = "psychology",
                    kind = UserCheck.KIND_SCALE,
                    question = "What is the author's stance toward AI?",
                    lowLabel = "Skeptical",
                    highLabel = "Enthusiastic",
                    levels = 5,
                    colorScheme = UserCheck.COLOR_SIDES,
                    fingerprint =
                        computeFingerprint(
                            UserCheck.KIND_SCALE,
                            "What is the author's stance toward AI?",
                            "Skeptical",
                            "Enthusiastic",
                            5,
                            null,
                        ),
                    createdAt = nowMs,
                ),
                UserCheck(
                    name = "Politics",
                    iconKey = "balance",
                    kind = UserCheck.KIND_SCALE,
                    question = "Does this piece lean politically left or right?",
                    lowLabel = "Left",
                    highLabel = "Right",
                    levels = 5,
                    colorScheme = UserCheck.COLOR_SIDES,
                    fingerprint =
                        computeFingerprint(
                            UserCheck.KIND_SCALE,
                            "Does this piece lean politically left or right?",
                            "Left",
                            "Right",
                            5,
                            null,
                        ),
                    createdAt = nowMs,
                ),
            )

        fun formatAnswerLabel(check: UserCheck, answer: ParsedCheckAnswer): String =
            formatAnswerLabel(check, answer.value, answer.choiceIndex)

        fun formatAnswerLabel(check: UserCheck, value: Double, choiceIndex: Int?): String {
            val pct = (value.coerceIn(0.0, 1.0) * 100.0).roundToInt()
            return when (check.kind) {
                UserCheck.KIND_YESNO -> {
                    val yes = value >= 0.5
                    val label =
                        if (yes) check.highLabel?.ifBlank { null } ?: "Yes"
                        else check.lowLabel?.ifBlank { null } ?: "No"
                    "$label · $pct%"
                }
                UserCheck.KIND_SCALE -> {
                    val levels = TriagePrompts.scaleLevels(check)
                    val idx = (value.coerceIn(0.0, 1.0) * (levels.size - 1)).roundToInt().coerceIn(0, levels.lastIndex)
                    "${levels[idx]} · $pct/100"
                }
                UserCheck.KIND_CHOICE -> {
                    val options = TriagePrompts.parseCheckOptions(check)
                    val opt = choiceIndex?.let { options.getOrNull(it) } ?: "Choice"
                    "$opt · $pct%"
                }
                else -> "$pct%"
            }
        }
    }
}
