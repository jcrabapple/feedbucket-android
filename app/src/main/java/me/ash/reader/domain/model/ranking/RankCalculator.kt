package me.ash.reader.domain.model.ranking

import me.ash.reader.infrastructure.ai.AiTriageSettings
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/** T14 (SPEC-TRIAGE-v1) — stream ordering modes. Chronological (DEFAULT) stays default. */
enum class StreamSortOrder {
    DEFAULT,
    FOR_YOU,
    SIGNAL,
    FACTS,
    LEAST_HYPE,
    CHECK_HIGH,
    CHECK_LOW,
}

/** T14/T22 (SPEC-TRIAGE-v1) — optional score and custom-check bounds on a stream. */
data class ScoreBounds(
    val minSignal: Double? = null,
    val minFacts: Double? = null,
    val maxHype: Double? = null,
    val checkId: Long? = null,
    val checkMin: Double? = null,
    val checkMax: Double? = null,
    val checkChoiceIndex: Int? = null,
) {
    val isActive: Boolean
        get() =
            minSignal != null ||
                minFacts != null ||
                maxHype != null ||
                checkId != null

    companion object {
        val NONE = ScoreBounds()
    }
}

/** Factors governing "For you" rank computation (T13). */
data class RankingFactors(
    val source: Double = 1.0,
    val signal: Double = 1.0,
    val facts: Double = 1.0,
    val hype: Double = 1.0,
    val story: Double = 1.0,
    /** Reserved extension slot for deferred AI Keywords (T26). */
    val keywords: Double = 1.0,
    val halfLifeHours: Int = AiTriageSettings.DEFAULT_HALF_LIFE_HOURS,
) {
    companion object {
        fun fromSettings(settings: AiTriageSettings): RankingFactors =
            RankingFactors(
                source = settings.rankingSourceFactor,
                signal = settings.rankingSignalFactor,
                facts = settings.rankingFactsFactor,
                hype = settings.rankingHypeFactor,
                story = settings.rankingStoryFactor,
                keywords = 1.0,
                halfLifeHours = settings.rankingHalfLifeHours,
            )
    }
}

/** Raw inputs for one article's rank computation. */
data class RankInput(
    /** Feed weight in `[0.1, 2.0]`, default `1.0` neutral. */
    val feedWeight: Double = 1.0,
    val signal: Double? = null,
    val facts: Double? = null,
    val hype: Double? = null,
    /** Distinct visible feeds carrying the story (including this article); 1 if standalone. */
    val storySize: Int = 1,
    /** Reserved extension slot for deferred AI Keywords sum (-2.0..+2.0); 0.0 in v1 (T26). */
    val keywordPoints: Double = 0.0,
    /** `publishedAt ?: date` in epoch millis. */
    val publishedAtMs: Long,
)

/** Weighted point breakdown displayed in the explainable "Why?" sheet (T16). */
data class RankBreakdown(
    val total: Double,
    val source: Double,
    val signal: Double,
    val facts: Double,
    val hype: Double,
    val story: Double,
    val keywords: Double,
    val freshness: Double,
    val ageHours: Double,
)

/**
 * T13 (SPEC-TRIAGE-v1) — single-source Kotlin "For you" ranking calculator
 * (Hotaru additive log-odds point formula: `+1.0 pt` = 1 freshness half-life).
 *
 * Powers BOTH `ListGeneration` ordering (`sortKey`) and the explainable "Why?"
 * sheet (`breakdown`), eliminating SQL/Kotlin drift and avoiding SQLite `log2()`
 * incompatibility on Android API 26–33.
 */
object RankCalculator {

    /** 2026-01-01T00:00:00Z — fixed epoch matching Hotaru's `RANK_EPOCH`. */
    const val RANK_EPOCH_MS = 1_767_225_600_000L
    const val MAX_STORY_POINTS = 2.0
    const val MAX_KEYWORD_POINTS = 2.0
    private const val HOUR_MS = 3_600_000.0
    private val LN2 = ln(2.0)

    private fun log2(x: Double): Double = ln(x) / LN2

    /** Weighted quality points (time-independent). Unscored parts contribute 0.0. */
    fun qualityPoints(input: RankInput, factors: RankingFactors): Double {
        val clampedWeight = input.feedWeight.coerceIn(0.1, 2.0)
        val baseSource = log2(clampedWeight)
        val baseSignal = input.signal?.let { (it.coerceIn(0.0, 1.0) - 0.5) * 2.0 } ?: 0.0
        val baseFacts = input.facts?.let { (it.coerceIn(0.0, 1.0) - 0.5) * 2.0 } ?: 0.0
        val baseHype = input.hype?.let { (0.5 - it.coerceIn(0.0, 1.0)) * 2.0 } ?: 0.0
        val baseStory = min(MAX_STORY_POINTS, log2(max(1, input.storySize).toDouble()))
        val baseKeywords = input.keywordPoints.coerceIn(-MAX_KEYWORD_POINTS, MAX_KEYWORD_POINTS)

        return factors.source * baseSource +
            factors.signal * baseSignal +
            factors.facts * baseFacts +
            factors.hype * baseHype +
            factors.story * baseStory +
            factors.keywords * baseKeywords
    }

    /**
     * Epoch-stable integer sort key in thousandths of a point (descending).
     * Sorting by `quality - age / halfLife` is equivalent to sorting by
     * `quality + (publishedAt - RANK_EPOCH_MS) / halfLife` because `now` is
     * constant across all rows in a snapshot.
     */
    fun sortKey(input: RankInput, factors: RankingFactors): Long {
        val halfLifeMs = max(1, factors.halfLifeHours).toDouble() * HOUR_MS
        val quality = qualityPoints(input, factors)
        val timePoints = (input.publishedAtMs - RANK_EPOCH_MS).toDouble() / halfLifeMs
        return ((quality + timePoints) * 1000.0).roundToLong()
    }

    /** Exact point breakdown relative to [nowMs] for the "Why?" UI (T16). */
    fun breakdown(
        input: RankInput,
        factors: RankingFactors,
        nowMs: Long,
    ): RankBreakdown {
        val clampedWeight = input.feedWeight.coerceIn(0.1, 2.0)
        val halfLifeHours = max(1, factors.halfLifeHours).toDouble()
        val ageHours = (nowMs - input.publishedAtMs).toDouble() / HOUR_MS

        val source = factors.source * log2(clampedWeight)
        val signal = factors.signal * (input.signal?.let { (it.coerceIn(0.0, 1.0) - 0.5) * 2.0 } ?: 0.0)
        val facts = factors.facts * (input.facts?.let { (it.coerceIn(0.0, 1.0) - 0.5) * 2.0 } ?: 0.0)
        val hype = factors.hype * (input.hype?.let { (0.5 - it.coerceIn(0.0, 1.0)) * 2.0 } ?: 0.0)
        val story = factors.story * min(MAX_STORY_POINTS, log2(max(1, input.storySize).toDouble()))
        val keywords = factors.keywords * input.keywordPoints.coerceIn(-MAX_KEYWORD_POINTS, MAX_KEYWORD_POINTS)
        val freshness = -ageHours / halfLifeHours
        val total = source + signal + facts + hype + story + keywords + freshness

        return RankBreakdown(
            total = total,
            source = source,
            signal = signal,
            facts = facts,
            hype = hype,
            story = story,
            keywords = keywords,
            freshness = freshness,
            ageHours = ageHours,
        )
    }

    /** True iff an item's scores satisfy [bounds]. Active bounds exclude unscored (`null`) items. */
    fun matchesScoreBounds(
        signal: Double?,
        facts: Double?,
        hype: Double?,
        bounds: ScoreBounds,
    ): Boolean {
        if (bounds.minSignal != null && (signal == null || signal < bounds.minSignal)) return false
        if (bounds.minFacts != null && (facts == null || facts < bounds.minFacts)) return false
        if (bounds.maxHype != null && (hype == null || hype > bounds.maxHype)) return false
        return true
    }
}
