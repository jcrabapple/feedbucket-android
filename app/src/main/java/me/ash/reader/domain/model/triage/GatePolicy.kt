package me.ash.reader.domain.model.triage

import me.ash.reader.infrastructure.ai.AiTriageSettings
import kotlin.math.roundToInt

/**
 * T8/T9 (SPEC-TRIAGE-v1) — pure Gate filtering, interest resolution, and retry
 * backoff policy. Shared across `TriageService`, `DownloadService`, `ScopeSql`,
 * and Filtered-view UI so every surface evaluates the exact same predicate.
 */
object GatePolicy {

    const val MAX_RETRIES = 3
    const val BATCH_CAP = 25

    private val RETRY_BACKOFF_MS = longArrayOf(
        2L * 60_000L,  // retry 1: 2 min
        5L * 60_000L,  // retry 2: 5 min
        15L * 60_000L, // retry 3: 15 min
    )

    /**
     * Live filtering verdict (T8): zero API calls needed when the user moves
     * [threshold] or toggles [feedAlwaysShow]. Untriaged / failed / skipped
     * items fail open (`false`).
     */
    fun isFiltered(
        triage: ArticleTriage?,
        feedAlwaysShow: Boolean,
        gateActive: Boolean,
        threshold: Double,
    ): Boolean {
        if (!gateActive || feedAlwaysShow || triage == null) return false
        if (triage.status != ArticleTriage.STATUS_DONE) return false
        return when (triage.gateReason) {
            ArticleTriage.REASON_EMPTY -> true
            ArticleTriage.REASON_WORTH -> triage.worth != null && triage.worth < threshold
            else -> false
        }
    }

    /** Human-readable explanation shown on cards in the Filtered view (T10). */
    fun filterReasonLabel(triage: ArticleTriage, threshold: Double): String {
        if (triage.gateReason == ArticleTriage.REASON_EMPTY) {
            return "Too little text (< ${TriagePrompts.MIN_GATE_TEXT_CHARS} chars)"
        }
        val worthPct = ((triage.worth ?: 0.0) * 100.0).roundToInt()
        val thresholdPct = (threshold * 100.0).roundToInt()
        return "Worth $worthPct% · below $thresholdPct% threshold"
    }

    /** Exponential backoff delay in ms for 1-based [nextRetryCount] (1..3). */
    fun retryBackoffMs(nextRetryCount: Int): Long {
        if (nextRetryCount <= 0) return RETRY_BACKOFF_MS.first()
        val idx = (nextRetryCount - 1).coerceIn(0, RETRY_BACKOFF_MS.lastIndex)
        return RETRY_BACKOFF_MS[idx]
    }

    /**
     * Resolves reader interests for `state.reader_interests` (T7): uses the
     * user's configured list when non-empty; otherwise falls back dynamically
     * to distinct feed group names and `feed.tags` tokens.
     */
    fun resolveInterests(
        configuredInterests: List<String>,
        groupNames: List<String>,
        feedTagsCsvList: List<String>,
    ): List<String> {
        if (configuredInterests.isNotEmpty()) {
            return configuredInterests.take(AiTriageSettings.MAX_INTERESTS)
        }
        val combined = LinkedHashSet<String>()
        groupNames
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals("Default", ignoreCase = true) }
            .forEach { combined.add(it) }
        feedTagsCsvList.forEach { csv ->
            csv.split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.equals("default", ignoreCase = true) }
                .forEach { combined.add(it) }
        }
        return combined
            .distinctBy { it.lowercase() }
            .sortedWith(String.CASE_INSENSITIVE_ORDER)
            .take(AiTriageSettings.MAX_INTERESTS)
    }

    /** Formats 0..1 score as integer 0..100 for display and TalkBack. */
    fun scorePercent(value: Double?): Int? =
        value?.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0)?.let { (it * 100.0).roundToInt() }
}
