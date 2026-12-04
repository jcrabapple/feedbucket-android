package me.ash.reader.domain.model.triage

import me.ash.reader.domain.service.UserCheckService
import me.ash.reader.infrastructure.ai.JevAnswer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T7/T21/T30 (SPEC-TRIAGE-v1) — JVM suite for [TriagePrompts] and [TriageParser]
 * covering Jev continuous scores, missing-worth fallback trigger, chat JSON +
 * fenced JSON fallback, and custom check encoding/parsing.
 */
class TriagePromptsAndParserTest {

    private val sponsoredCheck =
        UserCheck(
            id = 1L,
            name = "Sponsored",
            iconKey = "campaign",
            kind = UserCheck.KIND_YESNO,
            question = "Is this sponsored?",
            lowLabel = "Editorial",
            highLabel = "Sponsored",
            fingerprint = "fp-spon",
            createdAt = 1L,
        )

    private val depthCheck =
        UserCheck(
            id = 2L,
            name = "Depth",
            iconKey = "menu_book",
            kind = UserCheck.KIND_SCALE,
            question = "How deep is the reasoning?",
            lowLabel = "Surface",
            highLabel = "Deep",
            levels = 5,
            fingerprint = "fp-depth",
            createdAt = 1L,
        )

    private val campCheck =
        UserCheck(
            id = 3L,
            name = "Camp",
            iconKey = "label",
            kind = UserCheck.KIND_CHOICE,
            question = "Which camp?",
            optionsJson = UserCheckService.encodeOptions(listOf("Optimists", "Skeptics")),
            fingerprint = "fp-camp",
            createdAt = 1L,
        )

    @Test
    fun parseJevNormalizesContinuousScoresAndCustomChecks() {
        val answers =
            mapOf(
                "worth" to JevAnswer.Noul(0.742),
                "signal" to JevAnswer.Score(2.25),
                "facts" to JevAnswer.Score(1.5),
                "hype" to JevAnswer.Score(0.3),
                "check_1" to JevAnswer.Noul(0.08),
                "check_2_applies" to JevAnswer.Noul(0.91),
                "check_2" to JevAnswer.Score(3.0),
                "check_3_applies" to JevAnswer.Noul(0.80),
                "check_3" to JevAnswer.Choice("o2", mapOf("o1" to 0.2, "o2" to 0.8)),
            )

        val parsed =
            TriageParser.parseJev(
                model = "typesafe/jev-1.14",
                answers = answers,
                checks = listOf(sponsoredCheck, depthCheck, campCheck),
            )

        assertEquals(ArticleTriage.ENGINE_JEV, parsed.engine)
        assertEquals(0.742, parsed.worth, 1e-6)
        assertEquals(0.75, parsed.signal!!, 1e-6)
        assertEquals(0.50, parsed.facts!!, 1e-6)
        assertEquals(0.10, parsed.hype!!, 1e-6)
        assertEquals(3, parsed.checks.size)

        val c1 = parsed.checks[0]
        assertNull(c1.applies)
        assertEquals(0.08, c1.value, 1e-6)

        val c2 = parsed.checks[1]
        assertEquals(0.91, c2.applies!!, 1e-6)
        assertEquals(0.75, c2.value, 1e-6) // 3.0 / (5 - 1)

        val c3 = parsed.checks[2]
        assertEquals(1, c3.choiceIndex)
        assertEquals(0.80, c3.value, 1e-6)
    }

    @Test
    fun parseJevThrowsWhenWorthIsMissing() {
        var threw = false
        try {
            TriageParser.parseJev("typesafe/jev-1.14", mapOf("signal" to JevAnswer.Score(2.0)))
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Missing worth must throw to trigger chat fallback", threw)
    }

    @Test
    fun parseChatFallbackHandlesMarkdownFencesAndDiscreteLevels() {
        val raw =
            """
            ```json
            {
              "worth": true,
              "hype": 0,
              "facts": 3,
              "signal": 2,
              "check_1": false,
              "check_2_applies": true,
              "check_2": 4,
              "check_3_applies": false,
              "check_3": "o1"
            }
            ```
            """.trimIndent()
        val parsed =
            TriageParser.parseChatFallback(
                model = "google/gemini-2.5-flash-lite",
                content = raw,
                checks = listOf(sponsoredCheck, depthCheck, campCheck),
            )
        assertEquals(ArticleTriage.ENGINE_FALLBACK, parsed.engine)
        assertEquals(1.0, parsed.worth, 1e-6)
        assertEquals(0.0, parsed.hype!!, 1e-6)
        assertEquals(1.0, parsed.facts!!, 1e-6)
        assertEquals(0.667, parsed.signal!!, 1e-6)
        assertEquals(3, parsed.checks.size)
        assertEquals(0.0, parsed.checks[0].value, 1e-6)
        assertEquals(1.0, parsed.checks[1].value, 1e-6)
        assertEquals(0.0, parsed.checks[2].applies!!, 1e-6)
    }

    @Test
    fun buildJevQuestionsIncludesAppliesOnlyForScaleAndChoice() {
        val q = TriagePrompts.buildJevQuestions(listOf(sponsoredCheck, depthCheck, campCheck))
        assertTrue(q.containsKey("worth"))
        assertTrue(q.containsKey("signal"))
        assertTrue(q.containsKey("facts"))
        assertTrue(q.containsKey("hype"))
        assertTrue(q.containsKey("check_1"))
        assertTrue(!q.containsKey("check_1_applies"))
        assertTrue(q.containsKey("check_2_applies"))
        assertTrue(q.containsKey("check_2"))
        assertTrue(q.containsKey("check_3_applies"))
        assertTrue(q.containsKey("check_3"))
    }
}
