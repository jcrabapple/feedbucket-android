package me.ash.reader.infrastructure.db

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import me.ash.reader.domain.model.account.*
import me.ash.reader.domain.model.account.security.DESUtils
import me.ash.reader.domain.model.article.ArchivedArticle
import me.ash.reader.domain.model.article.Article
import me.ash.reader.domain.model.download.ArticleDownload
import me.ash.reader.domain.model.download.DownloadAsset
import me.ash.reader.domain.model.feed.Feed
import me.ash.reader.domain.model.group.Group
import me.ash.reader.domain.model.importing.ImportIdentity
import me.ash.reader.domain.model.importing.ImportRun
import me.ash.reader.domain.model.position.ListPosition
import me.ash.reader.domain.model.position.ReadingPosition
import me.ash.reader.domain.model.rule.ActionRule
import me.ash.reader.domain.model.rule.StateApplyBefore
import me.ash.reader.domain.model.rule.StateApplyRun
import me.ash.reader.domain.model.search.SavedSearch
import me.ash.reader.domain.model.summary.ArticleSummary
import me.ash.reader.domain.model.triage.AiCallLog
import me.ash.reader.domain.model.triage.ArticleCheckAnswer
import me.ash.reader.domain.model.triage.ArticleFeedback
import me.ash.reader.domain.model.triage.ArticleStory
import me.ash.reader.domain.model.triage.ArticleTriage
import me.ash.reader.domain.model.triage.Story
import me.ash.reader.domain.model.triage.TasteChange
import me.ash.reader.domain.model.triage.TasteReview
import me.ash.reader.domain.model.triage.UserCheck
import me.ash.reader.domain.repository.AccountDao
import me.ash.reader.domain.repository.ActionRuleDao
import me.ash.reader.domain.repository.AiCallLogDao
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.domain.repository.ArticleFeedbackDao
import me.ash.reader.domain.repository.ArticleSummaryDao
import me.ash.reader.domain.repository.ArticleTriageDao
import me.ash.reader.domain.repository.DownloadDao
import me.ash.reader.domain.repository.FeedDao
import me.ash.reader.domain.repository.GroupDao
import me.ash.reader.domain.repository.ImportDao
import me.ash.reader.domain.repository.PositionDao
import me.ash.reader.domain.repository.SavedSearchDao
import me.ash.reader.domain.repository.StateApplyDao
import me.ash.reader.domain.repository.StoryDao
import me.ash.reader.domain.repository.TasteReviewDao
import me.ash.reader.domain.repository.UserCheckDao
import me.ash.reader.infrastructure.preference.*
import me.ash.reader.ui.ext.toInt
import java.util.*

@Database(
    entities = [
        Account::class, Feed::class, Article::class, Group::class, ArchivedArticle::class,
        SavedSearch::class, ActionRule::class,
        ArticleDownload::class, DownloadAsset::class,
        ListPosition::class, ReadingPosition::class,
        ImportRun::class, ImportIdentity::class,
        StateApplyRun::class, StateApplyBefore::class,
        ArticleFts::class,
        ArticleSummary::class,
        AiCallLog::class,
        ArticleTriage::class,
        ArticleFeedback::class,
        TasteReview::class,
        TasteChange::class,
        UserCheck::class,
        ArticleCheckAnswer::class,
        Story::class,
        ArticleStory::class,
    ],
    version = 12,
    // NOTE: the upstream AutoMigrations (5->6, 5->7, 6->7) were converted to
    // explicit Migration objects below: with v8 entity changes, Room's KSP
    // re-derives auto-migrations against the changed entities and clobbers
    // the committed 5/6/7.json baselines. Explicit migrations pin the SQL.
)
@TypeConverters(
    AndroidDatabase.DateConverters::class,
    AccountTypeConverters::class,
    SyncIntervalConverters::class,
    SyncOnStartConverters::class,
    SyncOnlyOnWiFiConverters::class,
    SyncOnlyWhenChargingConverters::class,
    KeepArchivedConverters::class,
    SyncBlockListConverters::class,
)
abstract class AndroidDatabase : RoomDatabase() {

    abstract fun accountDao(): AccountDao
    abstract fun feedDao(): FeedDao
    abstract fun articleDao(): ArticleDao
    abstract fun groupDao(): GroupDao
    abstract fun savedSearchDao(): SavedSearchDao
    abstract fun actionRuleDao(): ActionRuleDao
    abstract fun downloadDao(): DownloadDao
    abstract fun positionDao(): PositionDao
    abstract fun importDao(): ImportDao
    abstract fun stateApplyDao(): StateApplyDao
    abstract fun articleSummaryDao(): ArticleSummaryDao
    abstract fun aiCallLogDao(): AiCallLogDao
    abstract fun articleTriageDao(): ArticleTriageDao
    abstract fun articleFeedbackDao(): ArticleFeedbackDao
    abstract fun tasteReviewDao(): TasteReviewDao
    abstract fun userCheckDao(): UserCheckDao
    abstract fun storyDao(): StoryDao

    companion object {

        private var instance: AndroidDatabase? = null

        fun getInstance(context: Context): AndroidDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AndroidDatabase::class.java,
                    "Reader"
                )
                    .addMigrations(*allMigrations)
                    .addCallback(NormalizationBackfill.CALLBACK)
                    .build().also {
                        instance = it
                    }
            }
        }
    }

    class DateConverters {

        @TypeConverter
        fun toDate(dateLong: Long?): Date? {
            return dateLong?.let { Date(it) }
        }

        @TypeConverter
        fun fromDate(date: Date?): Long? {
            return date?.time
        }
    }
}

val allMigrations = arrayOf(
    MIGRATION_1_2,
    MIGRATION_2_3,
    MIGRATION_3_4,
    MIGRATION_4_5,
    MIGRATION_5_6,
    MIGRATION_6_7,
    MIGRATION_7_8,
    MIGRATION_8_9,
    MIGRATION_9_10,
    MIGRATION_10_11,
    MIGRATION_11_12,
)

@Suppress("ClassName")
object MIGRATION_1_2 : Migration(1, 2) {

    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            ALTER TABLE article ADD COLUMN img TEXT DEFAULT NULL
            """.trimIndent()
        )
    }
}

@Suppress("ClassName")
object MIGRATION_2_3 : Migration(2, 3) {

    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            ALTER TABLE article ADD COLUMN updateAt INTEGER DEFAULT ${System.currentTimeMillis()}
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE account ADD COLUMN syncInterval INTEGER NOT NULL DEFAULT ${SyncIntervalPreference.default.value}
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE account ADD COLUMN syncOnStart INTEGER NOT NULL DEFAULT ${SyncOnStartPreference.default.value.toInt()}
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE account ADD COLUMN syncOnlyOnWiFi INTEGER NOT NULL DEFAULT ${SyncOnlyOnWiFiPreference.default.value.toInt()}
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE account ADD COLUMN syncOnlyWhenCharging INTEGER NOT NULL DEFAULT ${SyncOnlyWhenChargingPreference.default.value.toInt()}
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE account ADD COLUMN keepArchived INTEGER NOT NULL DEFAULT ${KeepArchivedPreference.default.value}
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE account ADD COLUMN syncBlockList TEXT NOT NULL DEFAULT ''
            """.trimIndent()
        )
    }
}

@Suppress("ClassName")
object MIGRATION_3_4 : Migration(3, 4) {

    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            ALTER TABLE account ADD COLUMN securityKey TEXT DEFAULT '${DESUtils.empty}'
            """.trimIndent()
        )
    }
}

@Suppress("ClassName")
object MIGRATION_4_5 : Migration(4, 5) {

    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            ALTER TABLE account ADD COLUMN lastArticleId TEXT DEFAULT NULL
            """.trimIndent()
        )
    }
}

/**
 * Former AutoMigration(5, 6) — exact SQL preserved from the Room-generated
 * auto-migration (5.json -> 6.json diff: feed.isBrowser only).
 */
@Suppress("ClassName")
object MIGRATION_5_6 : Migration(5, 6) {

    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            ALTER TABLE feed ADD COLUMN isBrowser INTEGER NOT NULL DEFAULT 0
            """.trimIndent()
        )
    }
}

/**
 * Former AutoMigration(6, 7) — exact SQL preserved from the Room-generated
 * auto-migration (6.json -> 7.json diff: archived_article table only).
 */
@Suppress("ClassName")
object MIGRATION_6_7 : Migration(6, 7) {

    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `archived_article` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `feedId` TEXT NOT NULL, `link` TEXT NOT NULL, FOREIGN KEY(`feedId`) REFERENCES `feed`(`id`) ON UPDATE CASCADE ON DELETE CASCADE )
            """.trimIndent()
        )
    }
}

/**
 * S5 — the ONE v1 schema migration (S1): upstream v7 -> final v8 data shape.
 *
 * Pure SQL (plus the post-migration Kotlin normalization backfill,
 * [NormalizationBackfill], wired as a RoomDatabase callback — SQLite
 * `lower()` is ASCII-only and cannot produce the canonical S12a shadows).
 *
 * - §2.1/§2.2: article/feed columns, all NOT NULL DEFAULT so ALTER is safe.
 * - §2.3: new tables with Room's EXACT generated DDL (copied from the
 *   Room-generated createAllTables in 8.json), plus the indices Room
 *   declares there.
 * - S5.4: `article_fts` Room-exact external-content FTS4 DDL, then the
 *   existing-corpus backfill `INSERT INTO article_fts(article_fts)
 *   VALUES('rebuild')` (SQLite creates external-content FTS tables EMPTY).
 *   NO hand-written content-sync triggers: Room owns
 *   `room_fts_content_sync_*` and re-creates them in onPostMigrate.
 * - S5.5: `feed.tags` backfill from the feed's group name (lowercased) so
 *   `tag:` queries work on pre-existing libraries.
 * - The `*Lower` shadows are added with DEFAULT '' and deliberately NOT
 *   backfilled here (see [NormalizationBackfill]).
 */
@Suppress("ClassName")
object MIGRATION_7_8 : Migration(7, 8) {

    override fun migrate(database: SupportSQLiteDatabase) {
        // §2.1 article columns
        database.execSQL("ALTER TABLE article ADD COLUMN guid TEXT NOT NULL DEFAULT ''")
        database.execSQL("ALTER TABLE article ADD COLUMN originalContent TEXT")
        database.execSQL("ALTER TABLE article ADD COLUMN contentChangedAt INTEGER")
        database.execSQL("ALTER TABLE article ADD COLUMN isUpdated INTEGER NOT NULL DEFAULT 0")
        database.execSQL("ALTER TABLE article ADD COLUMN readAt INTEGER")
        database.execSQL("ALTER TABLE article ADD COLUMN extractedAt INTEGER")
        database.execSQL("ALTER TABLE article ADD COLUMN publishedAt INTEGER")
        database.execSQL("ALTER TABLE article ADD COLUMN stateVersion INTEGER NOT NULL DEFAULT 0")
        database.execSQL("ALTER TABLE article ADD COLUMN titleLower TEXT NOT NULL DEFAULT ''")
        database.execSQL("ALTER TABLE article ADD COLUMN shortLower TEXT NOT NULL DEFAULT ''")
        database.execSQL("ALTER TABLE article ADD COLUMN rawLower TEXT NOT NULL DEFAULT ''")
        database.execSQL("ALTER TABLE article ADD COLUMN fullLower TEXT NOT NULL DEFAULT ''")

        // §2.2 feed columns
        database.execSQL("ALTER TABLE feed ADD COLUMN siteUrl TEXT NOT NULL DEFAULT ''")
        database.execSQL("ALTER TABLE feed ADD COLUMN muted INTEGER NOT NULL DEFAULT 0")
        database.execSQL("ALTER TABLE feed ADD COLUMN showUpdates INTEGER NOT NULL DEFAULT 1")
        database.execSQL("ALTER TABLE feed ADD COLUMN tags TEXT NOT NULL DEFAULT ''")
        database.execSQL("ALTER TABLE feed ADD COLUMN lastFetchedAt INTEGER")
        database.execSQL("ALTER TABLE feed ADD COLUMN etag TEXT")

        // §2.3 new tables — Room-exact DDL from 8.json
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS `saved_search` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `query` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
        )
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS `action_rule` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `type` TEXT NOT NULL DEFAULT 'standard', `title` TEXT NOT NULL DEFAULT '', `query` TEXT NOT NULL DEFAULT '', `allFeeds` INTEGER NOT NULL DEFAULT 1, `feedIds` TEXT NOT NULL DEFAULT '', `groupIds` TEXT NOT NULL DEFAULT '', `effects` TEXT NOT NULL DEFAULT 'mark_read', `createdAt` INTEGER NOT NULL)"
        )
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS `article_download` (`articleId` TEXT NOT NULL, `state` TEXT NOT NULL DEFAULT 'pending', `textBytes` INTEGER NOT NULL DEFAULT 0, `imageBytes` INTEGER NOT NULL DEFAULT 0, `imageCount` INTEGER NOT NULL DEFAULT 0, `expectedImageCount` INTEGER NOT NULL DEFAULT 0, `assetsComplete` INTEGER NOT NULL DEFAULT 0, `errorCause` TEXT, `attempts` INTEGER NOT NULL DEFAULT 0, `requestedAt` INTEGER NOT NULL, `lastAttemptAt` INTEGER, `completedAt` INTEGER, PRIMARY KEY(`articleId`), FOREIGN KEY(`articleId`) REFERENCES `article`(`id`) ON UPDATE CASCADE ON DELETE CASCADE )"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_article_download_state` ON `article_download` (`state`)"
        )
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS `download_asset` (`articleId` TEXT NOT NULL, `url` TEXT NOT NULL, `localPath` TEXT NOT NULL, `bytes` INTEGER NOT NULL, `sha256` TEXT NOT NULL, PRIMARY KEY(`articleId`, `url`), FOREIGN KEY(`articleId`) REFERENCES `article`(`id`) ON UPDATE CASCADE ON DELETE CASCADE )"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_download_asset_articleId` ON `download_asset` (`articleId`)"
        )
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS `list_position` (`scopeKey` TEXT NOT NULL, `anchorArticleId` TEXT, `anchorItemIndex` INTEGER NOT NULL DEFAULT 0, `anchorOffsetPx` INTEGER NOT NULL DEFAULT 0, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`scopeKey`))"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_list_position_updatedAt` ON `list_position` (`updatedAt`)"
        )
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS `reading_position` (`articleId` TEXT NOT NULL, `scrollRatioPx` INTEGER NOT NULL DEFAULT 0, `contentHeightPx` INTEGER NOT NULL DEFAULT 0, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`articleId`), FOREIGN KEY(`articleId`) REFERENCES `article`(`id`) ON UPDATE CASCADE ON DELETE CASCADE )"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_reading_position_updatedAt` ON `reading_position` (`updatedAt`)"
        )
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS `import_run` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `kind` TEXT NOT NULL, `sourceFingerprint` TEXT NOT NULL, `sourceUri` TEXT, `sourcePath` TEXT, `state` TEXT NOT NULL, `startedAt` INTEGER NOT NULL, `finishedAt` INTEGER, `countsJson` TEXT NOT NULL DEFAULT '{}')"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_import_run_state` ON `import_run` (`state`)"
        )
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS `import_identity` (`source` TEXT NOT NULL, `sourceId` TEXT NOT NULL, `targetKind` TEXT NOT NULL, `targetId` TEXT NOT NULL, `importRunId` INTEGER NOT NULL, `importedAt` INTEGER NOT NULL, `createdByRunId` INTEGER, `stateStamp` TEXT NOT NULL DEFAULT '', PRIMARY KEY(`source`, `sourceId`, `targetKind`))"
        )
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS `state_apply_run` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `ruleId` INTEGER, `kind` TEXT NOT NULL DEFAULT 'apply_to_existing', `startedAt` INTEGER NOT NULL, `finishedAt` INTEGER, `appliedCount` INTEGER NOT NULL DEFAULT 0, `undoneAt` INTEGER, `undoRestoredCount` INTEGER NOT NULL DEFAULT 0, `undoSkippedCount` INTEGER NOT NULL DEFAULT 0)"
        )
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS `state_apply_before` (`runId` INTEGER NOT NULL, `articleId` TEXT NOT NULL, `wasUnread` INTEGER NOT NULL, `wasStarred` INTEGER NOT NULL, `wasUpdated` INTEGER NOT NULL, `readAtBefore` INTEGER, `stateVersionAtApply` INTEGER NOT NULL, PRIMARY KEY(`runId`, `articleId`), FOREIGN KEY(`runId`) REFERENCES `state_apply_run`(`id`) ON UPDATE CASCADE ON DELETE CASCADE , FOREIGN KEY(`articleId`) REFERENCES `article`(`id`) ON UPDATE CASCADE ON DELETE CASCADE )"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_state_apply_before_articleId` ON `state_apply_before` (`articleId`)"
        )

        // S5.4 FTS — Room-exact external-content DDL, then corpus backfill.
        // Room owns the content-sync triggers (onPostMigrate); none here.
        database.execSQL(
            "CREATE VIRTUAL TABLE IF NOT EXISTS `article_fts` USING FTS4(`title` TEXT NOT NULL, `shortDescription` TEXT NOT NULL, `rawDescription` TEXT NOT NULL, `fullContent` TEXT, content=`article`)"
        )
        database.execSQL("INSERT INTO article_fts(article_fts) VALUES('rebuild')")

        // S5.5 tags backfill from group name (lowercased) for tag: queries.
        database.execSQL(
            """
            UPDATE feed SET tags = lower((SELECT name FROM `group` AS g WHERE g.id = feed.groupId))
            WHERE tags = '' AND EXISTS (SELECT 1 FROM `group` AS g WHERE g.id = feed.groupId)
            """.trimIndent()
        )
    }
}

/**
 * E7 (SPEC-EXTRACT-v1, amendment E26.3) — the ONE post-v1 feature migration:
 * `feed.medianBodyLength` for the E6 adaptive teaser trigger. Single ALTER,
 * NOT NULL DEFAULT 0 so the ADD COLUMN is safe on populated tables. No SQL
 * backfill: 0 means "unknown until the next recompute" and is safe by E6 —
 * the trigger threshold degrades exactly like web's `feed_median_body_len →
 * 0` (floor `max(200, 0)` = 200 chars).
 */
@Suppress("ClassName")
object MIGRATION_8_9 : Migration(8, 9) {

    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            ALTER TABLE feed ADD COLUMN medianBodyLength INTEGER NOT NULL DEFAULT 0
            """.trimIndent()
        )
    }
}

/**
 * Review fix lane 6 — index the `archived_article.feedId` foreign key, the
 * last unindexed FK child column in the schema (Room KSP warned: "feedId
 * column references a foreign key but it is not part of an index. This may
 * trigger full table scans whenever parent table is modified"). The index
 * name is Room's generated `index_archived_article_feedId` — verified
 * against the committed 10.json export. Index-only migration: no table
 * rewrite, all rows preserved.
 *
 * NOTE: `article.feedId` was already indexed (`index_article_feedId`,
 * `@ColumnInfo(index = true)` since v8) — the review card named the wrong
 * table; the KSP warning came from `archived_article`.
 */
@Suppress("ClassName")
object MIGRATION_9_10 : Migration(9, 10) {

    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_archived_article_feedId` ON `archived_article` (`feedId`)"
        )
    }
}

/**
 * AI Summaries (schema v11) — the `article_summary` cache table: one row
 * per article holding the last generated summary, its model, whether the
 * summarized source was the extracted full content, and the creation time.
 * The `articleId` foreign key cascades on delete (derived data) and is
 * indexed. DDL is Room-exact (verified against the generated
 * AndroidDatabase_Impl createAllTables and the committed 11.json export).
 */
@Suppress("ClassName")
object MIGRATION_10_11 : Migration(10, 11) {

    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS `article_summary` (`articleId` TEXT NOT NULL, `summary` TEXT NOT NULL, `model` TEXT NOT NULL, `sourceIsFullContent` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`articleId`), FOREIGN KEY(`articleId`) REFERENCES `article`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_article_summary_articleId` ON `article_summary` (`articleId`)"
        )
    }
}

/**
 * T1 (SPEC-TRIAGE-v1, schema v12) — single consolidated migration for Waves
 * T1–T6: additive `feed.alwaysShow` + `feed.weight` columns and the nine
 * derived/overlay tables (`ai_call_log`, `article_triage`, `article_feedback`,
 * `taste_review`, `taste_change`, `user_check`, `article_check_answer`,
 * `story`, `article_story`) with every FK child column indexed. DDL is
 * Room-exact against committed `12.json`.
 */
@Suppress("ClassName")
object MIGRATION_11_12 : Migration(11, 12) {

    override fun migrate(database: SupportSQLiteDatabase) {
        // Additive feed columns
        database.execSQL("ALTER TABLE feed ADD COLUMN alwaysShow INTEGER NOT NULL DEFAULT 0")
        database.execSQL("ALTER TABLE feed ADD COLUMN weight REAL NOT NULL DEFAULT 1.0")

        // 1. ai_call_log
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS `ai_call_log` (`id` TEXT NOT NULL, `stage` TEXT NOT NULL, `articleId` TEXT, `kind` TEXT NOT NULL, `model` TEXT NOT NULL, `tokensIn` INTEGER NOT NULL DEFAULT 0, `tokensOut` INTEGER NOT NULL DEFAULT 0, `costUsd` REAL NOT NULL DEFAULT 0.0, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
        )
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_call_log_articleId` ON `ai_call_log` (`articleId`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_call_log_createdAt` ON `ai_call_log` (`createdAt`)")

        // 2. article_triage
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS `article_triage` (`articleId` TEXT NOT NULL, `status` TEXT NOT NULL DEFAULT 'pending', `gateReason` TEXT, `worth` REAL, `signal` REAL, `facts` REAL, `hype` REAL, `model` TEXT, `engine` TEXT, `triagedAt` INTEGER, `retryCount` INTEGER NOT NULL DEFAULT 0, `nextRetryAt` INTEGER, `errorMessage` TEXT, PRIMARY KEY(`articleId`), FOREIGN KEY(`articleId`) REFERENCES `article`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
        )
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_article_triage_articleId` ON `article_triage` (`articleId`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_article_triage_status` ON `article_triage` (`status`)")

        // 3. article_feedback
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS `article_feedback` (`articleId` TEXT NOT NULL, `vote` INTEGER NOT NULL DEFAULT 0, `voteReason` TEXT, `votedAt` INTEGER, `labels` TEXT NOT NULL DEFAULT '', `labeledAt` INTEGER, PRIMARY KEY(`articleId`), FOREIGN KEY(`articleId`) REFERENCES `article`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
        )
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_article_feedback_articleId` ON `article_feedback` (`articleId`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_article_feedback_votedAt` ON `article_feedback` (`votedAt`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_article_feedback_labeledAt` ON `article_feedback` (`labeledAt`)")

        // 4. taste_review
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS `taste_review` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `sinceAt` INTEGER NOT NULL, `untilAt` INTEGER NOT NULL, `voteCount` INTEGER NOT NULL DEFAULT 0, `labelCount` INTEGER NOT NULL DEFAULT 0, `agreementRate` REAL, `summary` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
        )
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_taste_review_untilAt` ON `taste_review` (`untilAt`)")

        // 5. taste_change
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS `taste_change` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `reviewId` INTEGER NOT NULL, `targetKind` TEXT NOT NULL, `targetId` TEXT NOT NULL, `targetName` TEXT NOT NULL, `fromWeight` REAL NOT NULL, `toWeight` REAL NOT NULL, `netVotes` INTEGER NOT NULL, `status` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, FOREIGN KEY(`reviewId`) REFERENCES `taste_review`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
        )
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_taste_change_reviewId` ON `taste_change` (`reviewId`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_taste_change_targetId` ON `taste_change` (`targetId`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_taste_change_status` ON `taste_change` (`status`)")

        // 6. user_check
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS `user_check` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `iconKey` TEXT NOT NULL, `kind` TEXT NOT NULL, `question` TEXT NOT NULL, `lowLabel` TEXT, `highLabel` TEXT, `levels` INTEGER, `optionsJson` TEXT, `colorScheme` TEXT NOT NULL DEFAULT 'high_good', `enabled` INTEGER NOT NULL DEFAULT 1, `position` INTEGER NOT NULL DEFAULT 0, `fingerprint` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
        )

        // 7. article_check_answer
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS `article_check_answer` (`articleId` TEXT NOT NULL, `checkId` INTEGER NOT NULL, `applies` REAL, `value` REAL NOT NULL, `choiceIndex` INTEGER, `questionFingerprint` TEXT NOT NULL, `model` TEXT NOT NULL, `checkedAt` INTEGER NOT NULL, PRIMARY KEY(`articleId`, `checkId`), FOREIGN KEY(`articleId`) REFERENCES `article`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`checkId`) REFERENCES `user_check`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
        )
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_article_check_answer_articleId` ON `article_check_answer` (`articleId`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_article_check_answer_checkId` ON `article_check_answer` (`checkId`)")

        // 8. story
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS `story` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL)"
        )
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_story_updatedAt` ON `story` (`updatedAt`)")

        // 9. article_story
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS `article_story` (`articleId` TEXT NOT NULL, `storyId` INTEGER NOT NULL, `matchKind` TEXT NOT NULL, `sameConfidence` REAL, `joinedAt` INTEGER NOT NULL, `userSplit` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`articleId`), FOREIGN KEY(`articleId`) REFERENCES `article`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`storyId`) REFERENCES `story`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
        )
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_article_story_articleId` ON `article_story` (`articleId`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_article_story_storyId` ON `article_story` (`storyId`)")
    }
}
