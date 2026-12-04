package me.ash.reader.domain.model.query

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T10/T30 (SPEC-TRIAGE-v1) — pins the extended S15/T10 ScopeSql view matrix:
 * - `unread` and `all` exclude gated-out rows when `gateThreshold != null` and no search query.
 * - `starred`, `recentlyRead`, `updated`, and ALL search queries NEVER gate out.
 * - `filtered` view shows ONLY gated-out rows (`EXISTS (...)`).
 * - `gateThreshold == null` produces zero gate SQL (100% legacy parity).
 */
class ScopeSqlGateTest {

    @Test
    fun gateAppliesOnlyToUnreadAndAllWithoutSearch() {
        val unread = ScopeSql.rows(1, "unread", null, null, false, null, emptyList(), gateThreshold = 0.35)
        assertTrue(unread.sql.contains("NOT EXISTS (SELECT 1 FROM article_triage"))
        assertTrue(unread.args.contains(0.35))

        val all = ScopeSql.rows(1, "all", null, null, false, null, emptyList(), gateThreshold = 0.40)
        assertTrue(all.sql.contains("NOT EXISTS (SELECT 1 FROM article_triage"))
        assertTrue(all.args.contains(0.40))

        // Starred, recentlyRead, updated NEVER gate out.
        for (view in listOf("starred", "recentlyRead", "updated")) {
            val built = ScopeSql.rows(1, view, null, null, false, null, emptyList(), gateThreshold = 0.35)
            assertFalse("$view must never gate out", built.sql.contains("article_triage"))
        }

        // Active search query NEVER gates out.
        val search = SearchQuery.parse("kotlin")
        val searched = ScopeSql.rows(1, "unread", null, null, false, search, emptyList(), gateThreshold = 0.35)
        assertFalse("Search must never gate out", searched.sql.contains("article_triage"))

        // Null threshold leaves SQL untouched.
        val off = ScopeSql.rows(1, "unread", null, null, false, null, emptyList(), gateThreshold = null)
        assertFalse(off.sql.contains("article_triage"))
    }

    @Test
    fun filteredViewShowsOnlyGatedOutItems() {
        val filtered = ScopeSql.rows(1, "filtered", null, null, false, null, emptyList(), gateThreshold = 0.45)
        assertTrue(filtered.sql.contains("EXISTS (SELECT 1 FROM article_triage"))
        assertFalse(filtered.sql.contains("NOT EXISTS"))
        assertTrue(filtered.args.contains(0.45))
    }
}
