package me.ash.reader.domain.service

import me.ash.reader.domain.model.triage.ArticleFeedback
import me.ash.reader.domain.model.triage.TasteChange
import me.ash.reader.domain.repository.FeedbackWithContext
import me.ash.reader.domain.repository.LabeledArticleScore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T18/T19/T30 (SPEC-TRIAGE-v1) — JVM suite for [TasteService]'s pure
 * `taste_examples` selector, vote-to-feed weight planner, next-step resolver,
 * and AI-vs-user label agreement calculator.
 */
class TasteServiceTest {

    private fun fb(
        id: String,
        feedId: String,
        vote: Int = 0,
        reason: String? = null,
        labels: String = "",
        weight: Double = 1.0,
    ) = FeedbackWithContext(
        articleId = id,
        title = "Title $id",
        feedId = feedId,
        feedName = "Feed $feedId",
        feedWeight = weight,
        vote = vote,
        voteReason = reason,
        votedAt = if (vote != 0) 1000L else null,
        labels = labels,
        labeledAt = if (labels.isNotEmpty()) 1000L else null,
    )

    @Test
    fun selectTasteExamplesEnforcesOnePerFeedPerSideAndAlternates() {
        val rows =
            listOf(
                fb("a1", "f1", vote = 1),
                fb("a2", "f1", vote = 1), // duplicate feed on liked side -> skipped
                fb("a3", "f2", labels = "signal"), // liked via Signal label
                fb("a4", "f1", vote = -1, reason = ArticleFeedback.REASON_CLICKBAIT),
                fb("a5", "f3", labels = "hype"), // disliked via Hype label
            )
        val examples = TasteService.selectTasteExamples(rows)
        assertEquals(4, examples.size)
        assertEquals("liked", examples[0].verdict)
        assertEquals("disliked", examples[1].verdict)
        assertEquals("liked", examples[2].verdict)
        assertEquals("disliked", examples[3].verdict)
        assertTrue(examples[1].why!!.contains("clickbait"))
    }

    @Test
    fun planFeedChangesAppliesNudgeAtTwoAndProposesStepAtFour() {
        // 4 upvotes on f1 (weight 1.0): net = +4 -> auto-nudge 1.0 -> 1.1 AND propose 1.1 -> 1.5.
        // 2 "bad source" downvotes on f2 (weight 1.0): net = -4 (-2 each) -> nudge 1.0 -> 0.9 AND propose 0.9 -> 0.5.
        // 3 "not my topic" downvotes on f3 -> net = 0 -> no feed weight change!
        val votes =
            listOf(
                fb("u1", "f1", vote = 1),
                fb("u2", "f1", vote = 1),
                fb("u3", "f1", vote = 1),
                fb("u4", "f1", vote = 1),
                fb("d1", "f2", vote = -1, reason = ArticleFeedback.REASON_SOURCE),
                fb("d2", "f2", vote = -1, reason = ArticleFeedback.REASON_SOURCE),
                fb("t1", "f3", vote = -1, reason = ArticleFeedback.REASON_TOPIC),
                fb("t2", "f3", vote = -1, reason = ArticleFeedback.REASON_TOPIC),
                fb("t3", "f3", vote = -1, reason = ArticleFeedback.REASON_TOPIC),
            )
        val changes = TasteService.planFeedChanges(votes)

        val f1Applied = changes.first { it.feedId == "f1" && it.status == TasteChange.STATUS_APPLIED }
        val f1Proposed = changes.first { it.feedId == "f1" && it.status == TasteChange.STATUS_PROPOSED }
        assertEquals(1.0, f1Applied.fromWeight, 1e-6)
        assertEquals(1.1, f1Applied.toWeight, 1e-6)
        assertEquals(1.1, f1Proposed.fromWeight, 1e-6)
        assertEquals(1.5, f1Proposed.toWeight, 1e-6)

        val f2Applied = changes.first { it.feedId == "f2" && it.status == TasteChange.STATUS_APPLIED }
        val f2Proposed = changes.first { it.feedId == "f2" && it.status == TasteChange.STATUS_PROPOSED }
        assertEquals(0.9, f2Applied.toWeight, 1e-6)
        assertEquals(0.5, f2Proposed.toWeight, 1e-6)

        assertTrue(changes.none { it.feedId == "f3" })
    }

    @Test
    fun computeAgreementScoresLabelsAgainstHalfThreshold() {
        val rows =
            listOf(
                LabeledArticleScore("a1", "signal,facts", 1000L, signal = 0.8, facts = 0.3, hype = 0.1),
                LabeledArticleScore("a2", "hype", 1000L, signal = 0.2, facts = 0.2, hype = 0.6),
            )
        val stats = TasteService.computeAgreement(rows)
        assertEquals(3, stats.total)
        assertEquals(2, stats.agreed) // signal=0.8 (agree), facts=0.3 (disagree), hype=0.6 (agree)
        assertEquals(2.0 / 3.0, stats.rate!!, 1e-6)
    }
}
