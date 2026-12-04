package me.ash.reader.domain.model.ranking

import me.ash.reader.domain.data.GenerationRanker
import me.ash.reader.domain.repository.ArticleRankProjection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T13/T14/T25/T30 (SPEC-TRIAGE-v1) — JVM suite for [RankCalculator] and
 * [GenerationRanker]: Hotaru numerical parity, null-neutrality, epoch
 * invariance, score bounds, and non-destructive Story Collapse + `userSplit`.
 */
class RankCalculatorAndPagingTest {

    @Test
    fun hotaruWorkedExampleMatchesPointFormula() {
        // Hotaru docs/ranking.md example (adapted without keywords):
        // 12h old, source weight More (1.5 -> +0.585), Signal 0.75 (+0.5),
        // Facts null (0.0), Hype 0.90 (-0.8), Story 1 (0.0), Freshness -0.5.
        val nowMs = RankCalculator.RANK_EPOCH_MS + 24L * 3_600_000L
        val pubMs = nowMs - 12L * 3_600_000L
        val input =
            RankInput(
                feedWeight = 1.5,
                signal = 0.75,
                facts = null,
                hype = 0.90,
                storySize = 1,
                publishedAtMs = pubMs,
            )
        val b = RankCalculator.breakdown(input, RankingFactors(), nowMs)
        assertEquals(0.585, b.source, 0.005)
        assertEquals(0.50, b.signal, 1e-6)
        assertEquals(0.0, b.facts, 1e-6)
        assertEquals(-0.80, b.hype, 1e-6)
        assertEquals(0.0, b.story, 1e-6)
        assertEquals(-0.50, b.freshness, 1e-6)
        assertEquals(-0.215, b.total, 0.01)
    }

    @Test
    fun epochSortKeyPreservesExactOrderingOfTotalBreakdown() {
        val nowMs = RankCalculator.RANK_EPOCH_MS + 100L * 3_600_000L
        val factors = RankingFactors(halfLifeHours = 24)
        val highSignalOlder =
            RankInput(feedWeight = 1.0, signal = 1.0, facts = 0.9, hype = 0.1, publishedAtMs = nowMs - 36L * 3_600_000L)
        val lowSignalNewer =
            RankInput(feedWeight = 0.5, signal = 0.2, facts = 0.2, hype = 0.9, publishedAtMs = nowMs - 2L * 3_600_000L)

        val b1 = RankCalculator.breakdown(highSignalOlder, factors, nowMs)
        val b2 = RankCalculator.breakdown(lowSignalNewer, factors, nowMs)
        assertTrue(b1.total > b2.total)
        assertTrue(
            RankCalculator.sortKey(highSignalOlder, factors) >
                RankCalculator.sortKey(lowSignalNewer, factors)
        )
    }

    @Test
    fun scoreBoundsExcludeUnscoredItemsAndGenerationRankerCollapsesStoriesNonDestructively() {
        val nowMs = 1_770_000_000_000L
        val p1 =
            ArticleRankProjection(
                articleId = "a1",
                feedId = "f1",
                dateMs = nowMs - 3_600_000L,
                publishedAtMs = nowMs - 3_600_000L,
                rowId = 1L,
                feedWeight = 1.0,
                feedAlwaysShow = false,
                triageStatus = "done",
                gateReason = "worth",
                worth = 0.9,
                signal = 0.8,
                facts = 0.7,
                hype = 0.1,
                storyId = 42L,
                storySplit = false,
            )
        // Later sibling in the same story from another feed.
        val p2 =
            p1.copy(
                articleId = "a2",
                feedId = "f2",
                dateMs = nowMs - 1_800_000L,
                publishedAtMs = nowMs - 1_800_000L,
                rowId = 2L,
                storyId = 42L,
                storySplit = false,
            )
        // Third sibling explicitly split by user -> stays standalone!
        val p3Split =
            p1.copy(
                articleId = "a3",
                feedId = "f3",
                dateMs = nowMs - 900_000L,
                publishedAtMs = nowMs - 900_000L,
                rowId = 3L,
                storyId = 42L,
                storySplit = true,
            )
        // Unscored item -> excluded when minSignal bound active.
        val p4Unscored =
            p1.copy(
                articleId = "a4",
                feedId = "f4",
                rowId = 4L,
                signal = null,
                facts = null,
                hype = null,
                storyId = null,
            )

        assertFalse(RankCalculator.matchesScoreBounds(null, null, null, ScoreBounds(minSignal = 0.5)))

        val out =
            GenerationRanker.process(
                projections = listOf(p1, p2, p3Split, p4Unscored),
                checkAnswersByArticle = emptyMap(),
                enabledChecksById = emptyMap(),
                sortOrder = StreamSortOrder.FOR_YOU,
                bounds = ScoreBounds(minSignal = 0.5),
                factors = RankingFactors(),
                collapseStories = true,
                gateThreshold = 0.35,
                nowMs = nowMs,
                sortAscendingDefault = false,
            )

        // p4 filtered by bound; p2 collapsed under earliest lead p1; p3Split kept standalone!
        val ids = out.rows.map { it.articleId }
        assertEquals(2, ids.size)
        assertTrue("a1" in ids)
        assertTrue("a3" in ids)
        assertFalse("a2" in ids)
        assertEquals(2, out.metaById["a1"]!!.storySize)
        assertEquals(listOf("a2"), out.metaById["a1"]!!.storySiblingIds)
        assertEquals(1, out.metaById["a3"]!!.storySize)
    }
}
