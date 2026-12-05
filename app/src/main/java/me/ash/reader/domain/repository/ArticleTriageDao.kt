package me.ash.reader.domain.repository

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import me.ash.reader.domain.model.triage.ArticleTriage

/**
 * T1/T7/T8 (SPEC-TRIAGE-v1) — DAO for per-article Gate & Signal/Facts/Hype triage.
 */
@Dao
interface ArticleTriageDao {

    @Upsert
    suspend fun upsert(triage: ArticleTriage)

    @Upsert
    suspend fun upsertAll(items: List<ArticleTriage>)

    @Query("SELECT * FROM article_triage WHERE articleId = :articleId")
    suspend fun getByArticleId(articleId: String): ArticleTriage?

    @Query("SELECT * FROM article_triage WHERE articleId = :articleId")
    fun observeByArticleId(articleId: String): Flow<ArticleTriage?>

    @Query("SELECT * FROM article_triage WHERE articleId IN (:articleIds)")
    suspend fun queryByArticleIds(articleIds: List<String>): List<ArticleTriage>

    @Query("DELETE FROM article_triage WHERE articleId = :articleId")
    suspend fun deleteByArticleId(articleId: String)

    @Query(
        """
        SELECT a.id FROM article a
        LEFT JOIN article_triage t ON t.articleId = a.id
        WHERE a.accountId = :accountId
          AND a.isUnread = 1
          AND a.date >= :enabledSinceMs
          AND (
              t.articleId IS NULL
              OR t.status = 'pending'
              OR (t.status = 'failed' AND t.retryCount < :maxRetries AND (t.nextRetryAt IS NULL OR t.nextRetryAt <= :nowMs))
          )
        ORDER BY a.date DESC, a.rowid DESC
        LIMIT :limit
        """
    )
    suspend fun queryEligibleIdsForTriage(
        accountId: Int,
        enabledSinceMs: Long,
        nowMs: Long,
        maxRetries: Int = 3,
        limit: Int = 25,
    ): List<String>

    @Query(
        """
        SELECT COUNT(*) FROM article a
        INNER JOIN article_triage t ON t.articleId = a.id
        WHERE a.accountId = :accountId
          AND a.isUnread = 1
          AND t.status = 'done'
        """
    )
    fun observeScoredUnreadCount(accountId: Int): Flow<Int>

    @Query(
        """
        SELECT COUNT(*) FROM article a
        LEFT JOIN article_triage t ON t.articleId = a.id
        WHERE a.accountId = :accountId
          AND a.isUnread = 1
          AND a.date >= :sinceMs
          AND (t.articleId IS NULL OR t.status = 'pending')
        """
    )
    fun observeWaitingUnreadCount(accountId: Int, sinceMs: Long): Flow<Int>

    @Query(
        """
        SELECT COUNT(*) FROM article a
        INNER JOIN feed f ON f.id = a.feedId
        INNER JOIN article_triage t ON t.articleId = a.id
        WHERE a.accountId = :accountId
          AND (:feedId IS NULL OR a.feedId = :feedId)
          AND (:groupId IS NULL OR f.groupId = :groupId)
          AND f.alwaysShow = 0
          AND t.status = 'done'
          AND (t.gateReason = 'empty' OR (t.gateReason = 'worth' AND t.worth IS NOT NULL AND t.worth < :threshold))
        """
    )
    suspend fun countFiltered(
        accountId: Int,
        feedId: String?,
        groupId: String?,
        threshold: Double,
    ): Int
}
