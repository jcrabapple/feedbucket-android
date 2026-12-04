package me.ash.reader.db

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.ash.reader.domain.model.triage.AiCallLog
import me.ash.reader.domain.model.triage.ArticleTriage
import me.ash.reader.infrastructure.db.AndroidDatabase
import me.ash.reader.infrastructure.db.MIGRATION_11_12
import me.ash.reader.infrastructure.db.allMigrations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * T1/T30 (SPEC-TRIAGE-v1) — MIGRATION_11_12 instrumented suite (schema v11 -> v12):
 *
 * - Validates exact schema match against committed `12.json` via
 *   `runMigrationsAndValidate`.
 * - Verifies v11 feed/article/summary fixture rows survive intact with
 *   `feed.alwaysShow = 0` and `feed.weight = 1.0`.
 * - Verifies app-path `Room.databaseBuilder(..., *allMigrations)` opens a
 *   v11 DB, round-trips `AiCallLogDao` & `ArticleTriageDao`, and cascades
 *   article deletion to `article_triage` while retaining `ai_call_log`.
 */
@RunWith(AndroidJUnit4::class)
class Migration11To12Test {

    @get:Rule
    val helper: MigrationTestHelper =
        MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            AndroidDatabase::class.java,
            emptyList(),
        )

    private fun seedV11(db: SupportSQLiteDatabase) {
        db.execSQL("INSERT INTO `group` (id, name, accountId) VALUES ('1\$g1', 'Tech', 1)")
        db.execSQL(
            "INSERT INTO feed (id, name, icon, url, groupId, accountId, isNotification, isFullContent, isBrowser, siteUrl, muted, showUpdates, tags, lastFetchedAt, etag, medianBodyLength) " +
                "VALUES ('1\$f1', 'Example Feed', NULL, 'https://example.com/feed.xml', '1\$g1', 1, 0, 1, 0, 'https://example.com', 0, 1, 'tech', 1700000000000, 'W/\"v11\"', 320)"
        )
        db.execSQL(
            "INSERT INTO article (id, date, title, author, rawDescription, shortDescription, fullContent, img, link, feedId, accountId, isUnread, isStarred, isReadLater, updateAt, guid, originalContent, contentChangedAt, isUpdated, readAt, extractedAt, publishedAt, stateVersion, titleLower, shortLower, rawLower, fullLower) " +
                "VALUES ('1\$a1', 1700000000000, 'Fixture One', 'Author A', '<p>body</p>', 'preview', NULL, NULL, 'https://example.com/1', '1\$f1', 1, 1, 0, 0, 1700000000000, 'guid-1', NULL, NULL, 0, NULL, NULL, 1699999999000, 2, 'fixture one', 'preview', 'body', '')"
        )
        db.execSQL(
            "INSERT INTO article_summary (articleId, summary, model, sourceIsFullContent, createdAt) " +
                "VALUES ('1\$a1', 'Cached summary', 'test/model', 0, 1700000001000)"
        )
    }

    @Test
    fun migrationPreservesV11DataAndValidatesAgainstV12Schema() {
        helper.createDatabase(TEST_DB, 11).also { seedV11(it) }.close()
        val db = helper.runMigrationsAndValidate(TEST_DB, 12, true, MIGRATION_11_12)

        db.query("SELECT name, alwaysShow, weight FROM feed WHERE id = '1\$f1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Example Feed", c.getString(0))
            assertEquals(0, c.getInt(1))
            assertEquals(1.0, c.getDouble(2), 1e-6)
        }
        db.query("SELECT summary FROM article_summary WHERE articleId = '1\$a1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Cached summary", c.getString(0))
        }
        db.close()
    }

    @Test
    fun appPathOpensV11AndRoundTripsNewDaosWithCascadeRules() = runBlocking {
        helper.createDatabase(TEST_DB_APP, 11).also { seedV11(it) }.close()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db =
            Room.databaseBuilder(context, AndroidDatabase::class.java, TEST_DB_APP)
                .addMigrations(*allMigrations)
                .build()

        val feed = db.feedDao().queryById("1\$f1")
        assertNotNull(feed)
        assertFalse(feed!!.alwaysShow)
        assertEquals(1.0, feed.weight, 1e-6)

        db.aiCallLogDao().insertIgnore(
            AiCallLog(
                id = "gen-1",
                stage = AiCallLog.STAGE_TRIAGE,
                articleId = "1\$a1",
                kind = AiCallLog.KIND_JEV,
                model = "typesafe/jev-1.14",
                tokensIn = 1200,
                tokensOut = 0,
                costUsd = 0.00005,
                createdAt = 1700000002000L,
            )
        )
        db.articleTriageDao().upsert(
            ArticleTriage(
                articleId = "1\$a1",
                status = ArticleTriage.STATUS_DONE,
                gateReason = ArticleTriage.REASON_WORTH,
                worth = 0.81,
                signal = 0.72,
                facts = 0.65,
                hype = 0.15,
                model = "typesafe/jev-1.14",
                engine = ArticleTriage.ENGINE_JEV,
                triagedAt = 1700000002000L,
            )
        )
        assertNotNull(db.articleTriageDao().getByArticleId("1\$a1"))

        // Deleting parent article cascades to article_triage, but keeps ai_call_log!
        db.openHelper.writableDatabase.execSQL("DELETE FROM article WHERE id = '1\$a1'")
        assertNull(db.articleTriageDao().getByArticleId("1\$a1"))
        assertEquals(
            0.00005,
            db.aiCallLogDao().sumCostBetween(1700000000000L, 1700000010000L),
            1e-9,
        )
        db.close()
    }

    companion object {
        private const val TEST_DB = "feedbucket-migration-11-to-12-test"
        private const val TEST_DB_APP = "feedbucket-migration-11-to-12-app-path-test"
    }
}
