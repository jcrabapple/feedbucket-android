package me.ash.reader.domain.model.triage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T8/T9/T30 (SPEC-TRIAGE-v1) — JVM suite for [GatePolicy] covering the live
 * threshold truth table, `<50`-char empty rule, `feed.alwaysShow` bypass,
 * fail-open behavior on untriaged/failed items, retry backoff, and interests.
 */
class GatePolicyTest {

    @Test
    fun liveFilteringTruthTable() {
        val scoredLow =
            ArticleTriage(
                articleId = "a1",
                status = ArticleTriage.STATUS_DONE,
                gateReason = ArticleTriage.REASON_WORTH,
                worth = 0.30,
            )
        val scoredEmpty =
            ArticleTriage(
                articleId = "a2",
                status = ArticleTriage.STATUS_DONE,
                gateReason = ArticleTriage.REASON_EMPTY,
            )
        val failed =
            ArticleTriage(
                articleId = "a3",
                status = ArticleTriage.STATUS_FAILED,
                gateReason = null,
            )

        // Threshold 0.35 filters worth=0.30; lowering threshold to 0.25 passes it instantly!
        assertTrue(GatePolicy.isFiltered(scoredLow, feedAlwaysShow = false, gateActive = true, threshold = 0.35))
        assertFalse(GatePolicy.isFiltered(scoredLow, feedAlwaysShow = false, gateActive = true, threshold = 0.25))
        assertFalse(GatePolicy.isFiltered(scoredLow, feedAlwaysShow = false, gateActive = true, threshold = 0.30))

        // Always show bypasses both worth and empty rules immediately.
        assertFalse(GatePolicy.isFiltered(scoredLow, feedAlwaysShow = true, gateActive = true, threshold = 0.90))
        assertFalse(GatePolicy.isFiltered(scoredEmpty, feedAlwaysShow = true, gateActive = true, threshold = 0.35))

        // Empty rule filters when alwaysShow is false regardless of threshold.
        assertTrue(GatePolicy.isFiltered(scoredEmpty, feedAlwaysShow = false, gateActive = true, threshold = 0.05))

        // Gate inactive, untriaged, or failed always fail open (never hidden).
        assertFalse(GatePolicy.isFiltered(scoredLow, feedAlwaysShow = false, gateActive = false, threshold = 0.95))
        assertFalse(GatePolicy.isFiltered(null, feedAlwaysShow = false, gateActive = true, threshold = 0.95))
        assertFalse(GatePolicy.isFiltered(failed, feedAlwaysShow = false, gateActive = true, threshold = 0.95))
    }

    @Test
    fun retryBackoffFollowsTwoFiveFifteenMinutes() {
        assertEquals(2L * 60_000L, GatePolicy.retryBackoffMs(1))
        assertEquals(5L * 60_000L, GatePolicy.retryBackoffMs(2))
        assertEquals(15L * 60_000L, GatePolicy.retryBackoffMs(3))
        assertEquals(15L * 60_000L, GatePolicy.retryBackoffMs(99))
    }

    @Test
    fun resolveInterestsFallsBackToGroupsAndTagsWhenUnconfigured() {
        assertEquals(
            listOf("Kotlin", "Rust"),
            GatePolicy.resolveInterests(
                configuredInterests = listOf("Kotlin", "Rust"),
                groupNames = listOf("News"),
                feedTagsCsvList = listOf("tech"),
            ),
        )
        assertEquals(
            listOf("Android", "Linux", "security"),
            GatePolicy.resolveInterests(
                configuredInterests = emptyList(),
                groupNames = listOf("Default", "Linux", "Android"),
                feedTagsCsvList = listOf("android,security", "default"),
            ),
        )
    }
}
