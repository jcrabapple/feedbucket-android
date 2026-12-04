package me.ash.reader.domain.service

import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import me.ash.reader.domain.model.triage.ArticleFeedback
import me.ash.reader.domain.model.triage.TasteChange
import me.ash.reader.domain.model.triage.TasteExample
import me.ash.reader.domain.model.triage.TasteReview
import me.ash.reader.domain.repository.ArticleFeedbackDao
import me.ash.reader.domain.repository.FeedDao
import me.ash.reader.domain.repository.FeedbackWithContext
import me.ash.reader.domain.repository.LabeledArticleScore
import me.ash.reader.domain.repository.TasteReviewDao
import me.ash.reader.infrastructure.db.AndroidDatabase
import me.ash.reader.infrastructure.di.IODispatcher
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

data class AgreementStats(
    val agreed: Int,
    val total: Int,
) {
    val rate: Double? get() = if (total == 0) null else agreed.toDouble() / total.toDouble()
}

data class WeeklyAgreementBucket(
    val weekStartMs: Long,
    val agreed: Int,
    val total: Int,
) {
    val rate: Double? get() = if (total == 0) null else agreed.toDouble() / total.toDouble()
}

/**
 * T17/T18/T19 (SPEC-TRIAGE-v1) — closed-loop Taste feedback engine:
 * 1. Builds up to 8 recent varied `taste_examples` (4 liked / 4 disliked,
 *    max 1 per feed per side, last 90d) for live Jev / fallback prompts.
 * 2. Runs deterministic zero-AI daily Taste Reviews in a single Room
 *    transaction: small automatic feed-weight nudges (`±0.1` at `|net| >= 2`),
 *    explicit proposals toward the next discrete step at `|net| >= 4`, full
 *    undo/apply/dismiss ledger, and 8-week AI-vs-user agreement tracking.
 */
@Singleton
class TasteService @Inject constructor(
    private val database: AndroidDatabase,
    private val feedbackDao: ArticleFeedbackDao,
    private val tasteReviewDao: TasteReviewDao,
    private val feedDao: FeedDao,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
) {

    /** Records or clears a user vote (`-1`, `0`, `+1`) with optional reason. */
    suspend fun recordVote(
        articleId: String,
        vote: Int,
        reason: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ) = withContext(ioDispatcher) {
        val clampedVote = vote.coerceIn(-1, 1)
        val existing = feedbackDao.getByArticleId(articleId)
        val nextReason = if (clampedVote == ArticleFeedback.VOTE_DOWN) reason else null
        feedbackDao.upsert(
            ArticleFeedback(
                articleId = articleId,
                vote = clampedVote,
                voteReason = nextReason,
                votedAt = if (clampedVote == 0) null else nowMs,
                labels = existing?.labels.orEmpty(),
                labeledAt = existing?.labeledAt,
            )
        )
    }

    /** Toggles one ground-truth score label (`signal`, `facts`, `hype`) for agreement tracking. */
    suspend fun toggleLabel(
        articleId: String,
        label: String,
        nowMs: Long = System.currentTimeMillis(),
    ) = withContext(ioDispatcher) {
        val norm = label.trim().lowercase()
        if (norm !in VALID_LABELS) return@withContext
        val existing = feedbackDao.getByArticleId(articleId)
        val current =
            existing?.labels
                ?.split(',')
                ?.map { it.trim().lowercase() }
                ?.filter { it in VALID_LABELS }
                ?.toMutableSet()
                ?: mutableSetOf()
        if (!current.add(norm)) {
            current.remove(norm)
        }
        val sortedCsv = current.sorted().joinToString(",")
        feedbackDao.upsert(
            ArticleFeedback(
                articleId = articleId,
                vote = existing?.vote ?: 0,
                voteReason = existing?.voteReason,
                votedAt = existing?.votedAt,
                labels = sortedCsv,
                labeledAt = if (sortedCsv.isEmpty()) null else nowMs,
            )
        )
    }

    /** T18 — up to 4 liked + 4 disliked examples from the last 90 days, interleaved. */
    suspend fun buildTasteExamples(nowMs: Long = System.currentTimeMillis()): List<TasteExample> =
        withContext(ioDispatcher) {
            val sinceMs = nowMs - TASTE_EXAMPLE_DAYS * DAY_MS
            val rows = feedbackDao.queryRecentFeedbackForExamples(sinceMs, limit = 200)
            selectTasteExamples(rows)
        }

    /**
     * T19 — runs one deterministic Taste Review inside a single Room
     * transaction (zero AI calls). Returns `null` when it is not yet due
     * (unless [force] is true) or when there are zero new votes and labels.
     */
    suspend fun runTasteReview(
        force: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
    ): TasteReview? =
        withContext(ioDispatcher) {
            database.withTransaction {
                val last = tasteReviewDao.queryLatestReview()
                if (last != null && !force && (nowMs - last.untilAt) < REVIEW_EVERY_MS) {
                    return@withTransaction null
                }
                val sinceMs = last?.untilAt ?: (nowMs - FIRST_REVIEW_DAYS * DAY_MS)
                if (sinceMs >= nowMs) return@withTransaction null

                val votes = feedbackDao.queryVotesBetween(sinceMs, nowMs)
                val labeled = feedbackDao.queryLabeledBetween(sinceMs, nowMs)
                if (votes.isEmpty() && labeled.isEmpty()) return@withTransaction null

                val planned = planFeedChanges(votes)
                val agreement = computeAgreement(labeled)
                val summary = formatSummary(votes.size, labeled.size, planned, agreement)

                val review =
                    TasteReview(
                        sinceAt = sinceMs,
                        untilAt = nowMs,
                        voteCount = votes.size,
                        labelCount = labeled.size,
                        agreementRate = agreement.rate,
                        summary = summary,
                        createdAt = nowMs,
                    )
                val reviewId = tasteReviewDao.insertReview(review)
                if (planned.isNotEmpty()) {
                    val entities =
                        planned.map { p ->
                            TasteChange(
                                reviewId = reviewId,
                                targetKind = TasteChange.TARGET_FEED,
                                targetId = p.feedId,
                                targetName = p.feedName,
                                fromWeight = p.fromWeight,
                                toWeight = p.toWeight,
                                netVotes = p.netVotes,
                                status = p.status,
                                createdAt = nowMs,
                            )
                        }
                    tasteReviewDao.insertChanges(entities)
                    for (p in planned) {
                        if (p.status == TasteChange.STATUS_APPLIED) {
                            feedDao.updateWeight(p.feedId, p.toWeight)
                        }
                    }
                }
                review.copy(id = reviewId)
            }
        }

    /** Reverts an applied change back to its recorded `fromWeight`. */
    suspend fun undoChange(changeId: Long): Boolean =
        withContext(ioDispatcher) {
            database.withTransaction {
                val change = tasteReviewDao.getChangeById(changeId) ?: return@withTransaction false
                if (change.status != TasteChange.STATUS_APPLIED) return@withTransaction false
                if (change.targetKind == TasteChange.TARGET_FEED) {
                    feedDao.updateWeight(change.targetId, change.fromWeight.coerceIn(MIN_WEIGHT, MAX_WEIGHT))
                }
                tasteReviewDao.updateChangeStatus(changeId, TasteChange.STATUS_UNDONE)
                true
            }
        }

    /** Applies a pending proposal, capturing the feed's CURRENT weight for future Undo. */
    suspend fun applyProposal(changeId: Long): Boolean =
        withContext(ioDispatcher) {
            database.withTransaction {
                val change = tasteReviewDao.getChangeById(changeId) ?: return@withTransaction false
                if (change.status != TasteChange.STATUS_PROPOSED) return@withTransaction false
                val currentWeight =
                    if (change.targetKind == TasteChange.TARGET_FEED) {
                        feedDao.queryById(change.targetId)?.weight ?: change.fromWeight
                    } else {
                        change.fromWeight
                    }
                if (change.targetKind == TasteChange.TARGET_FEED) {
                    feedDao.updateWeight(change.targetId, change.toWeight.coerceIn(MIN_WEIGHT, MAX_WEIGHT))
                }
                tasteReviewDao.updateChangeApplied(
                    id = changeId,
                    fromWeight = currentWeight,
                    status = TasteChange.STATUS_APPLIED,
                )
                true
            }
        }

    /** Dismisses a pending proposal without modifying any weight. */
    suspend fun dismissProposal(changeId: Long): Boolean =
        withContext(ioDispatcher) {
            val change = tasteReviewDao.getChangeById(changeId) ?: return@withContext false
            if (change.status != TasteChange.STATUS_PROPOSED) return@withContext false
            tasteReviewDao.updateChangeStatus(changeId, TasteChange.STATUS_DISMISSED)
            true
        }

    /** Computes overall + last 8 weeks (Mon–Sun UTC) AI-vs-user label agreement. */
    suspend fun getWeeklyAgreement(
        nowMs: Long = System.currentTimeMillis(),
    ): Pair<AgreementStats, List<WeeklyAgreementBucket>> =
        withContext(ioDispatcher) {
            val nowZdt = Instant.ofEpochMilli(nowMs).atZone(ZoneOffset.UTC)
            val thisMonday =
                nowZdt
                    .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                    .truncatedTo(ChronoUnit.DAYS)
            val eightWeeksStart = thisMonday.minusWeeks(7).toInstant().toEpochMilli()
            val allLabeled = feedbackDao.queryLabeledBetween(0L, nowMs)
            val overall = computeAgreement(allLabeled)

            val recent = allLabeled.filter { it.labeledAt >= eightWeeksStart }
            val buckets =
                (0..7).map { idx ->
                    val weekStart = thisMonday.minusWeeks((7 - idx).toLong()).toInstant().toEpochMilli()
                    val weekEnd = thisMonday.minusWeeks((6 - idx).toLong()).toInstant().toEpochMilli()
                    val slice = recent.filter { it.labeledAt >= weekStart && it.labeledAt < weekEnd }
                    val stats = computeAgreement(slice)
                    WeeklyAgreementBucket(
                        weekStartMs = weekStart,
                        agreed = stats.agreed,
                        total = stats.total,
                    )
                }
            overall to buckets
        }

    internal data class PlannedFeedChange(
        val feedId: String,
        val feedName: String,
        val fromWeight: Double,
        val toWeight: Double,
        val netVotes: Int,
        val status: String,
    )

    companion object {
        const val TASTE_EXAMPLES_PER_SIDE = 4
        const val TASTE_EXAMPLE_DAYS = 90L
        const val REVIEW_EVERY_MS = 86_400_000L
        const val FIRST_REVIEW_DAYS = 30L
        private const val DAY_MS = 86_400_000L

        const val MIN_WEIGHT = 0.1
        const val MAX_WEIGHT = 2.0
        const val SOURCE_NUDGE = 0.1
        const val NUDGE_MIN_NET = 2
        const val PROPOSE_MIN_NET = 4
        val SOURCE_STEPS = listOf(0.25, 0.5, 1.0, 1.5, 2.0)

        private val VALID_LABELS =
            setOf(
                ArticleFeedback.LABEL_SIGNAL,
                ArticleFeedback.LABEL_FACTS,
                ArticleFeedback.LABEL_HYPE,
            )

        private fun round2(value: Double): Double = (value * 100.0).roundToInt() / 100.0

        /** Pure T18 example selector (unit-tested directly). */
        internal fun selectTasteExamples(rows: List<FeedbackWithContext>): List<TasteExample> {
            val liked = mutableListOf<TasteExample>()
            val disliked = mutableListOf<TasteExample>()
            val likedFeeds = HashSet<String>()
            val dislikedFeeds = HashSet<String>()

            for (row in rows) {
                val labels =
                    row.labels
                        .split(',')
                        .map { it.trim().lowercase() }
                        .filter { it.isNotEmpty() }
                val verdict =
                    when {
                        row.vote == ArticleFeedback.VOTE_UP -> "liked"
                        row.vote == ArticleFeedback.VOTE_DOWN -> "disliked"
                        ArticleFeedback.LABEL_SIGNAL in labels -> "liked"
                        ArticleFeedback.LABEL_HYPE in labels -> "disliked"
                        else -> null
                    } ?: continue

                val targetList = if (verdict == "liked") liked else disliked
                val usedFeeds = if (verdict == "liked") likedFeeds else dislikedFeeds
                if (targetList.size >= TASTE_EXAMPLES_PER_SIDE || !usedFeeds.add(row.feedId)) continue

                val whyParts = mutableListOf<String>()
                labels.forEach { whyParts += it.replaceFirstChar { ch -> ch.uppercase() } }
                if (row.vote == ArticleFeedback.VOTE_DOWN && !row.voteReason.isNullOrBlank()) {
                    whyParts +=
                        when (row.voteReason) {
                            ArticleFeedback.REASON_TOPIC -> "not my topic"
                            ArticleFeedback.REASON_SOURCE -> "bad source"
                            ArticleFeedback.REASON_CLICKBAIT -> "clickbait"
                            else -> row.voteReason
                        }
                }
                targetList +=
                    TasteExample(
                        title = row.title,
                        source = row.feedName,
                        verdict = verdict,
                        why = whyParts.joinToString(", ").ifBlank { null },
                    )
            }

            // Alternate liked / disliked so both sides are balanced.
            val result = mutableListOf<TasteExample>()
            for (i in 0 until TASTE_EXAMPLES_PER_SIDE) {
                liked.getOrNull(i)?.let { result += it }
                disliked.getOrNull(i)?.let { result += it }
            }
            return result
        }

        /** Pure T19 vote-to-feed weight signal mapping (Hotaru parity). */
        internal fun feedVoteSignal(vote: Int, reason: String?): Int {
            if (vote > 0) return 1
            if (vote < 0) {
                return when (reason) {
                    ArticleFeedback.REASON_TOPIC -> 0
                    ArticleFeedback.REASON_SOURCE -> -2
                    ArticleFeedback.REASON_CLICKBAIT -> -1
                    else -> -1
                }
            }
            return 0
        }

        /** Next discrete step above or below [weight] in [SOURCE_STEPS]. */
        internal fun nextSourceStep(weight: Double, direction: Int): Double {
            val steps = if (direction > 0) SOURCE_STEPS else SOURCE_STEPS.reversed()
            return steps.firstOrNull { step ->
                if (direction > 0) step > weight + 0.001 else step < weight - 0.001
            } ?: weight
        }

        /** Pure T19 change planner over a period's votes. */
        internal fun planFeedChanges(votes: List<FeedbackWithContext>): List<PlannedFeedChange> {
            data class Acc(val feedId: String, val feedName: String, val weight: Double, var net: Int)
            val byFeed = LinkedHashMap<String, Acc>()
            for (v in votes) {
                val sig = feedVoteSignal(v.vote, v.voteReason)
                if (sig == 0) continue
                val acc = byFeed.getOrPut(v.feedId) { Acc(v.feedId, v.feedName, v.feedWeight, 0) }
                acc.net += sig
            }
            val planned = mutableListOf<PlannedFeedChange>()
            for (acc in byFeed.values) {
                val dir = acc.net.sign
                if (dir == 0) continue
                var after = acc.weight
                if (abs(acc.net) >= NUDGE_MIN_NET) {
                    val nudged = round2((acc.weight + dir * SOURCE_NUDGE).coerceIn(MIN_WEIGHT, MAX_WEIGHT))
                    if (abs(nudged - acc.weight) > 0.0001) {
                        planned +=
                            PlannedFeedChange(
                                feedId = acc.feedId,
                                feedName = acc.feedName,
                                fromWeight = acc.weight,
                                toWeight = nudged,
                                netVotes = acc.net,
                                status = TasteChange.STATUS_APPLIED,
                            )
                        after = nudged
                    }
                }
                if (abs(acc.net) >= PROPOSE_MIN_NET) {
                    val step = nextSourceStep(after, dir)
                    if (abs(step - after) > 0.0001) {
                        planned +=
                            PlannedFeedChange(
                                feedId = acc.feedId,
                                feedName = acc.feedName,
                                fromWeight = after,
                                toWeight = step,
                                netVotes = acc.net,
                                status = TasteChange.STATUS_PROPOSED,
                            )
                    }
                }
            }
            return planned.sortedWith(compareByDescending<PlannedFeedChange> { abs(it.netVotes) }.thenBy { it.feedName })
        }

        /** Pure T19 AI-vs-user label agreement calculator (`>= 0.5` agrees). */
        internal fun computeAgreement(rows: List<LabeledArticleScore>): AgreementStats {
            var agreed = 0
            var total = 0
            for (row in rows) {
                val labels =
                    row.labels
                        .split(',')
                        .map { it.trim().lowercase() }
                        .filter { it in VALID_LABELS }
                for (label in labels) {
                    val score =
                        when (label) {
                            ArticleFeedback.LABEL_SIGNAL -> row.signal
                            ArticleFeedback.LABEL_FACTS -> row.facts
                            ArticleFeedback.LABEL_HYPE -> row.hype
                            else -> null
                        } ?: continue
                    total += 1
                    if (score >= 0.5) agreed += 1
                }
            }
            return AgreementStats(agreed = agreed, total = total)
        }

        private fun formatSummary(
            voteCount: Int,
            labelCount: Int,
            planned: List<PlannedFeedChange>,
            agreement: AgreementStats,
        ): String {
            val parts = mutableListOf<String>()
            parts += "$voteCount ${if (voteCount == 1) "vote" else "votes"} and $labelCount ${if (labelCount == 1) "label" else "labels"} reviewed."
            val applied = planned.filter { it.status == TasteChange.STATUS_APPLIED }
            val proposed = planned.filter { it.status == TasteChange.STATUS_PROPOSED }
            if (applied.isNotEmpty()) {
                parts +=
                    "Adjusted: " +
                        applied.joinToString(", ") { "${it.feedName} ${"%.2f".format(it.fromWeight)} → ${"%.2f".format(it.toWeight)}" } +
                        "."
            }
            if (proposed.isNotEmpty()) {
                parts +=
                    "Proposed: " +
                        proposed.joinToString(", ") { "${it.feedName} ${"%.2f".format(it.fromWeight)} → ${"%.2f".format(it.toWeight)}" } +
                        "."
            }
            agreement.rate?.let { r ->
                parts += "AI agreed with ${(r * 100.0).roundToInt()}% of your labels (${agreement.agreed} of ${agreement.total})."
            }
            return parts.joinToString(" ")
        }
    }
}
