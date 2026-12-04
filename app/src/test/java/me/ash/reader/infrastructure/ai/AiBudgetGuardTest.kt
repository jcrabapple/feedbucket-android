package me.ash.reader.infrastructure.ai

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import me.ash.reader.domain.model.triage.AiCallLog
import me.ash.reader.domain.repository.AiCallLogDao
import me.ash.reader.domain.repository.ModelCostSummary
import me.ash.reader.domain.repository.StageCostSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * T4/T30 (SPEC-TRIAGE-v1) — JVM suite for [AiBudgetGuard]: calendar-month
 * windowing, hard cap enforcement (`$0` and `spent >= budget`), idempotent
 * call ID recording, and 7-day rolling monthly forecast math.
 */
class AiBudgetGuardTest {

    private class FakeAiCallLogDao : AiCallLogDao {
        private val rows = LinkedHashMap<String, AiCallLog>()

        override suspend fun insertIgnore(call: AiCallLog): Long {
            if (rows.containsKey(call.id)) return -1L
            rows[call.id] = call
            return rows.size.toLong()
        }

        override suspend fun sumCostBetween(startMs: Long, endMs: Long): Double =
            rows.values
                .filter { it.createdAt >= startMs && it.createdAt < endMs }
                .sumOf { it.costUsd }

        override fun observeCostSince(startMs: Long): Flow<Double> =
            flowOf(rows.values.filter { it.createdAt >= startMs }.sumOf { it.costUsd })

        override suspend fun countCallsForStageSince(stage: String, sinceMs: Long): Int =
            rows.values.count { it.stage == stage && it.createdAt >= sinceMs }

        override suspend fun queryStageSummariesSince(sinceMs: Long): List<StageCostSummary> =
            rows.values
                .filter { it.createdAt >= sinceMs }
                .groupBy { it.stage }
                .map { (stage, list) ->
                    StageCostSummary(
                        stage = stage,
                        callCount = list.size,
                        tokensIn = list.sumOf { it.tokensIn.toLong() },
                        tokensOut = list.sumOf { it.tokensOut.toLong() },
                        costUsd = list.sumOf { it.costUsd },
                    )
                }

        override suspend fun queryModelSummariesSince(sinceMs: Long): List<ModelCostSummary> =
            rows.values
                .filter { it.createdAt >= sinceMs }
                .groupBy { it.model to it.kind }
                .map { (key, list) ->
                    ModelCostSummary(
                        model = key.first,
                        kind = key.second,
                        callCount = list.size,
                        tokensIn = list.sumOf { it.tokensIn.toLong() },
                        tokensOut = list.sumOf { it.tokensOut.toLong() },
                        costUsd = list.sumOf { it.costUsd },
                    )
                }

        override suspend fun earliestCallAt(): Long? = rows.values.minOfOrNull { it.createdAt }

        override suspend fun queryRecent(sinceMs: Long, limit: Int): List<AiCallLog> =
            rows.values
                .filter { it.createdAt >= sinceMs }
                .sortedByDescending { it.createdAt }
                .take(limit)
    }

    private fun utcMs(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        LocalDateTime.of(year, month, day, hour, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    @Test
    fun zeroBudgetAlwaysBlocksAndMonthBoundaryResetsSpend() = runBlocking {
        val dao = FakeAiCallLogDao()
        val guard = AiBudgetGuard(dao)

        // Prior month spend must NOT count against the new month.
        val nov30 = utcMs(2026, 11, 30, 23)
        val dec01 = utcMs(2026, 12, 1, 1)
        guard.recordCall(
            id = "gen-nov",
            stage = AiCallLog.STAGE_TRIAGE,
            articleId = "a1",
            kind = AiCallLog.KIND_JEV,
            model = "typesafe/jev-1.14",
            usage = AiCallUsage(tokensIn = 1000, costUsd = 5.00),
            nowMs = nov30,
        )

        assertFalse(guard.isWithinBudget(budgetUsd = 0.0, nowMs = dec01, zoneId = ZoneOffset.UTC))
        assertTrue(guard.isWithinBudget(budgetUsd = 2.0, nowMs = dec01, zoneId = ZoneOffset.UTC))

        // Duplicate call ID must be ignored (never double-counted).
        guard.recordCall(
            id = "gen-dec-1",
            stage = AiCallLog.STAGE_TRIAGE,
            articleId = "a2",
            kind = AiCallLog.KIND_JEV,
            model = "typesafe/jev-1.14",
            usage = AiCallUsage(tokensIn = 1000, costUsd = 1.50),
            nowMs = dec01,
        )
        guard.recordCall(
            id = "gen-dec-1",
            stage = AiCallLog.STAGE_TRIAGE,
            articleId = "a2",
            kind = AiCallLog.KIND_JEV,
            model = "typesafe/jev-1.14",
            usage = AiCallUsage(tokensIn = 1000, costUsd = 1.50),
            nowMs = dec01,
        )
        assertTrue(guard.isWithinBudget(budgetUsd = 2.0, nowMs = dec01, zoneId = ZoneOffset.UTC))

        // Reaching cap blocks immediately.
        guard.recordCall(
            id = "gen-dec-2",
            stage = AiCallLog.STAGE_SUMMARY,
            articleId = "a3",
            kind = AiCallLog.KIND_CHAT,
            model = "google/gemini-2.5-flash-lite",
            usage = AiCallUsage(tokensIn = 2000, tokensOut = 200, costUsd = 0.50),
            nowMs = dec01 + 1_000L,
        )
        var threw = false
        try {
            guard.requireWithinBudget(budgetUsd = 2.0, nowMs = dec01 + 2_000L, zoneId = ZoneOffset.UTC)
        } catch (e: AiBudgetExceededException) {
            threw = true
            assertEquals(2.0, e.spentUsd, 1e-6)
        }
        assertTrue("requireWithinBudget must throw once spend reaches cap", threw)
    }

    @Test
    fun costOverviewComputesTodayMonthAndSevenDayForecast() = runBlocking {
        val dao = FakeAiCallLogDao()
        val guard = AiBudgetGuard(dao)

        // Ledger started 7 days before Dec 11 -> 20.5 days remaining in December (31 days).
        val dec04 = utcMs(2026, 12, 4, 12)
        val dec11 = utcMs(2026, 12, 11, 12)
        guard.recordCall(
            id = "g1",
            stage = AiCallLog.STAGE_TRIAGE,
            articleId = "a1",
            kind = AiCallLog.KIND_JEV,
            model = "typesafe/jev-1.14",
            usage = AiCallUsage(tokensIn = 1300, costUsd = 0.50),
            nowMs = dec04,
        )
        guard.recordCall(
            id = "g2",
            stage = AiCallLog.STAGE_TRIAGE,
            articleId = "a2",
            kind = AiCallLog.KIND_JEV,
            model = "typesafe/jev-1.14",
            usage = AiCallUsage(tokensIn = 1300, costUsd = 0.20),
            nowMs = dec11 - 60_000L,
        )

        val overview = guard.getCostOverview(budgetUsd = 5.0, nowMs = dec11, zoneId = ZoneOffset.UTC)
        assertEquals(0.20, overview.todayUsd, 1e-6)
        assertEquals(0.70, overview.monthUsd, 1e-6)
        assertEquals(4.30, overview.remainingUsd, 1e-6)
        // Daily rate over 7 days = 0.70 / 7 = 0.10/day; 20.5 days left -> 0.70 + 2.05 = 2.75
        assertEquals(2.75, overview.forecastMonthUsd, 0.01)
        assertEquals(1, overview.byStage.size)
        assertEquals(0.35, overview.avgCostPerCall30d[AiCallLog.STAGE_TRIAGE]!!, 1e-6)
    }
}
