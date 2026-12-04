package me.ash.reader.infrastructure.ai

import me.ash.reader.domain.model.triage.AiCallLog
import me.ash.reader.domain.repository.AiCallLogDao
import me.ash.reader.domain.repository.ModelCostSummary
import me.ash.reader.domain.repository.StageCostSummary
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max

/** Thrown before any network call when the current calendar month's AI budget is exhausted. */
class AiBudgetExceededException(
    val spentUsd: Double,
    val budgetUsd: Double,
) : Exception(
    "Monthly AI budget reached ($${"%.4f".format(spentUsd)} / $${"%.2f".format(budgetUsd)})"
)

data class AiCostOverview(
    val budgetUsd: Double,
    val todayUsd: Double,
    val monthUsd: Double,
    val remainingUsd: Double,
    val forecastMonthUsd: Double,
    val byStage: List<StageCostSummary>,
    val byModel: List<ModelCostSummary>,
    /** 30-day average cost per call by stage (for cost estimates). */
    val avgCostPerCall30d: Map<String, Double>,
)

/**
 * T4 (SPEC-TRIAGE-v1) — hard monthly budget enforcement and cost ledger
 * aggregator over [AiCallLogDao].
 */
@Singleton
class AiBudgetGuard @Inject constructor(
    private val aiCallLogDao: AiCallLogDao,
) {

    /**
     * Checks whether the current calendar month's spend is strictly below
     * [budgetUsd]. Throws [AiBudgetExceededException] when `budgetUsd <= 0.0`
     * or `spent >= budgetUsd`.
     */
    suspend fun requireWithinBudget(
        budgetUsd: Double,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ) {
        if (!budgetUsd.isFinite() || budgetUsd <= 0.0) {
            throw AiBudgetExceededException(spentUsd = 0.0, budgetUsd = 0.0)
        }
        val monthStart = monthStartMs(nowMs, zoneId)
        val spent = aiCallLogDao.sumCostBetween(monthStart, nowMs + 1L)
        if (spent >= budgetUsd) {
            throw AiBudgetExceededException(spentUsd = spent, budgetUsd = budgetUsd)
        }
    }

    /** Returns true iff another paid call is permitted under [budgetUsd]. */
    suspend fun isWithinBudget(
        budgetUsd: Double,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        if (!budgetUsd.isFinite() || budgetUsd <= 0.0) return false
        val monthStart = monthStartMs(nowMs, zoneId)
        val spent = aiCallLogDao.sumCostBetween(monthStart, nowMs + 1L)
        return spent < budgetUsd
    }

    /** Records one completed AI or Jev call idempotently (by generation ID). */
    suspend fun recordCall(
        id: String,
        stage: String,
        articleId: String?,
        kind: String,
        model: String,
        usage: AiCallUsage,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        aiCallLogDao.insertIgnore(
            AiCallLog(
                id = id,
                stage = stage,
                articleId = articleId,
                kind = kind,
                model = model,
                tokensIn = usage.tokensIn,
                tokensOut = usage.tokensOut,
                costUsd = usage.costUsd,
                createdAt = nowMs,
            )
        )
    }

    /** Builds the Settings → AI → Costs overview (today, month, 7-day forecast, breakdowns). */
    suspend fun getCostOverview(
        budgetUsd: Double,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): AiCostOverview {
        val monthStart = monthStartMs(nowMs, zoneId)
        val todayStart = todayStartMs(nowMs, zoneId)
        val sevenDaysAgo = nowMs - 7L * DAY_MS
        val thirtyDaysAgo = nowMs - 30L * DAY_MS

        val todayUsd = aiCallLogDao.sumCostBetween(todayStart, nowMs + 1L)
        val monthUsd = aiCallLogDao.sumCostBetween(monthStart, nowMs + 1L)
        val remainingUsd = max(0.0, budgetUsd - monthUsd)

        val recent7dUsd = aiCallLogDao.sumCostBetween(sevenDaysAgo, nowMs + 1L)
        val earliest = aiCallLogDao.earliestCallAt()
        val forecastMonthUsd =
            computeMonthForecast(
                monthUsd = monthUsd,
                recent7dUsd = recent7dUsd,
                earliestCallAtMs = earliest,
                nowMs = nowMs,
                zoneId = zoneId,
            )

        val byStage = aiCallLogDao.queryStageSummariesSince(monthStart)
        val byModel = aiCallLogDao.queryModelSummariesSince(monthStart)
        val stage30d = aiCallLogDao.queryStageSummariesSince(thirtyDaysAgo)
        val avg30d =
            stage30d
                .filter { it.callCount > 0 }
                .associate { it.stage to (it.costUsd / it.callCount.toDouble()) }

        return AiCostOverview(
            budgetUsd = budgetUsd,
            todayUsd = todayUsd,
            monthUsd = monthUsd,
            remainingUsd = remainingUsd,
            forecastMonthUsd = forecastMonthUsd,
            byStage = byStage,
            byModel = byModel,
            avgCostPerCall30d = avg30d,
        )
    }

    companion object {
        private const val DAY_MS = 86_400_000L

        fun monthStartMs(nowMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): Long {
            val zdt = Instant.ofEpochMilli(nowMs).atZone(zoneId)
            return zdt.withDayOfMonth(1).truncatedTo(ChronoUnit.DAYS).toInstant().toEpochMilli()
        }

        fun nextMonthStartMs(nowMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): Long {
            val zdt = Instant.ofEpochMilli(nowMs).atZone(zoneId)
            return zdt.withDayOfMonth(1)
                .plusMonths(1)
                .truncatedTo(ChronoUnit.DAYS)
                .toInstant()
                .toEpochMilli()
        }

        fun todayStartMs(nowMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): Long {
            val zdt = Instant.ofEpochMilli(nowMs).atZone(zoneId)
            return zdt.truncatedTo(ChronoUnit.DAYS).toInstant().toEpochMilli()
        }

        /**
         * Matches Hotaru's forecast rule (`docs/costs.md`): month spend so far
         * plus average daily spend over the last 7 days (or fewer if the ledger
         * is younger than 7 days) multiplied by days remaining in the month.
         */
        internal fun computeMonthForecast(
            monthUsd: Double,
            recent7dUsd: Double,
            earliestCallAtMs: Long?,
            nowMs: Long,
            zoneId: ZoneId,
        ): Double {
            if (earliestCallAtMs == null || recent7dUsd <= 0.0) return monthUsd
            val ledgerAgeDays =
                ((nowMs - earliestCallAtMs).toDouble() / DAY_MS.toDouble()).coerceIn(1.0, 7.0)
            val dailyRate = recent7dUsd / ledgerAgeDays
            val nextMonthStart = nextMonthStartMs(nowMs, zoneId)
            val daysLeft = max(0.0, (nextMonthStart - nowMs).toDouble() / DAY_MS.toDouble())
            return monthUsd + dailyRate * daysLeft
        }
    }
}
