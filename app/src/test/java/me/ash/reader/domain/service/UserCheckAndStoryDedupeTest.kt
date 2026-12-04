package me.ash.reader.domain.service

import me.ash.reader.domain.model.article.Article
import me.ash.reader.domain.model.triage.UserCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

/**
 * T20/T21/T24/T30 (SPEC-TRIAGE-v1) — JVM suite for [UserCheckService]
 * (starter templates, semantic fingerprinting) and [StoryDedupeService]
 * (canonical URL normalization, title-word shortlist, `same`/`sufficient` gate).
 */
class UserCheckAndStoryDedupeTest {

    @Test
    fun starterTemplatesAndSemanticFingerprinting() {
        val templates = UserCheckService.starterTemplates()
        assertEquals(4, templates.size)
        assertEquals(listOf("Sponsored", "Depth", "AI Stance", "Politics"), templates.map { it.name })

        val fp1 = UserCheckService.computeFingerprint(UserCheck.KIND_YESNO, "Is it sponsored?", "No", "Yes", null, null)
        val fp2 = UserCheckService.computeFingerprint(UserCheck.KIND_YESNO, "Is it sponsored?", "No", "Yes", null, null)
        val fp3 = UserCheckService.computeFingerprint(UserCheck.KIND_YESNO, "Is this an ad?", "No", "Yes", null, null)
        assertEquals(fp1, fp2)
        assertNotEquals(fp1, fp3)
    }

    @Test
    fun canonicalizeUrlStripsTrackingParamsFragmentsAndWww() {
        assertEquals(
            "example.com/posts/release?id=42",
            StoryDedupeService.canonicalizeUrl(
                "https://www.example.com/posts/release/?utm_source=rss&id=42&fbclid=xyz#comments"
            ),
        )
        assertEquals(
            StoryDedupeService.canonicalizeUrl("https://example.com/news/item"),
            StoryDedupeService.canonicalizeUrl("http://WWW.EXAMPLE.COM/news/item/?utm_medium=feed"),
        )
    }

    @Test
    fun shortlistFindsSharedEntityOrTwoWordsAndDeduplicatesByStory() {
        fun art(id: String, feedId: String, title: String) =
            Article(
                id = id,
                date = Date(1_770_000_000_000L),
                title = title,
                rawDescription = "body",
                shortDescription = "body",
                link = "https://example.com/$id",
                feedId = feedId,
                accountId = 1,
            )

        val others =
            listOf(
                art("a1", "f2", "Nvidia announces Blackwell Ultra GPU benchmarks"),
                art("a2", "f3", "Nvidia Blackwell Ultra shipping next quarter"), // same story 99L
                art("a3", "f4", "Sourdough bread tips for rainy weekends"),
            )
        val candidates =
            StoryDedupeService.shortlistCandidates(
                targetTitle = "Hands-on with Nvidia Blackwell Ultra silicon",
                others = others,
                feedNames = mapOf("f2" to "Ars", "f3" to "Verge", "f4" to "Baking"),
                storyIds = mapOf("a1" to 99L, "a2" to 99L),
            )
        // Baking excluded; a1 and a2 share storyId 99L so only ONE candidate represents story 99L!
        assertEquals(1, candidates.size)
        assertEquals(99L, candidates[0].existingStoryId)
    }

    @Test
    fun sameStoryConfirmationRequiresBothSameAndSufficientThresholds() {
        assertTrue(StoryDedupeService.isConfirmedSameStory(same = 0.50, sufficient = 0.80))
        assertTrue(StoryDedupeService.isConfirmedSameStory(same = 0.93, sufficient = 0.95))
        assertFalse(StoryDedupeService.isConfirmedSameStory(same = 0.49, sufficient = 0.99))
        assertFalse(StoryDedupeService.isConfirmedSameStory(same = 0.99, sufficient = 0.79))
    }
}
