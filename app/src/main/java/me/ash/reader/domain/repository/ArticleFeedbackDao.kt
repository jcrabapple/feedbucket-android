package me.ash.reader.domain.repository

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import me.ash.reader.domain.model.triage.ArticleFeedback

data class FeedbackWithContext(
    val articleId: String,
    val title: String,
    val feedId: String,
    val feedName: String,
    val feedWeight: Double,
    val vote: Int,
    val voteReason: String?,
    val votedAt: Long?,
    val labels: String,
    val labeledAt: Long?,
)

data class LabeledArticleScore(
    val articleId: String,
    val labels: String,
    val labeledAt: Long,
    val signal: Double?,
    val facts: Double?,
    val hype: Double?,
)

/**
 * T1/T17/T18/T19 (SPEC-TRIAGE-v1) — DAO for user votes & score agreement labels.
 */
@Dao
interface ArticleFeedbackDao {

    @Upsert
    suspend fun upsert(feedback: ArticleFeedback)

    @Query("SELECT * FROM article_feedback WHERE articleId = :articleId")
    suspend fun getByArticleId(articleId: String): ArticleFeedback?

    @Query("SELECT * FROM article_feedback WHERE articleId = :articleId")
    fun observeByArticleId(articleId: String): Flow<ArticleFeedback?>

    @Query(
        """
        SELECT fb.articleId AS articleId,
               a.title AS title,
               f.id AS feedId,
               f.name AS feedName,
               f.weight AS feedWeight,
               fb.vote AS vote,
               fb.voteReason AS voteReason,
               fb.votedAt AS votedAt,
               fb.labels AS labels,
               fb.labeledAt AS labeledAt
        FROM article_feedback fb
        INNER JOIN article a ON a.id = fb.articleId
        INNER JOIN feed f ON f.id = a.feedId
        WHERE (fb.votedAt IS NOT NULL AND fb.votedAt > :sinceMs)
           OR (fb.labeledAt IS NOT NULL AND fb.labeledAt > :sinceMs)
        ORDER BY MAX(COALESCE(fb.votedAt, 0), COALESCE(fb.labeledAt, 0)) DESC
        LIMIT :limit
        """
    )
    suspend fun queryRecentFeedbackForExamples(sinceMs: Long, limit: Int = 200): List<FeedbackWithContext>

    @Query(
        """
        SELECT fb.articleId AS articleId,
               a.title AS title,
               f.id AS feedId,
               f.name AS feedName,
               f.weight AS feedWeight,
               fb.vote AS vote,
               fb.voteReason AS voteReason,
               fb.votedAt AS votedAt,
               fb.labels AS labels,
               fb.labeledAt AS labeledAt
        FROM article_feedback fb
        INNER JOIN article a ON a.id = fb.articleId
        INNER JOIN feed f ON f.id = a.feedId
        WHERE fb.vote <> 0
          AND fb.votedAt IS NOT NULL
          AND fb.votedAt > :sinceMs
          AND fb.votedAt <= :untilMs
        """
    )
    suspend fun queryVotesBetween(sinceMs: Long, untilMs: Long): List<FeedbackWithContext>

    @Query(
        """
        SELECT fb.articleId AS articleId,
               fb.labels AS labels,
               fb.labeledAt AS labeledAt,
               t.signal AS signal,
               t.facts AS facts,
               t.hype AS hype
        FROM article_feedback fb
        LEFT JOIN article_triage t ON t.articleId = fb.articleId
        WHERE fb.labels <> ''
          AND fb.labeledAt IS NOT NULL
          AND fb.labeledAt > :sinceMs
          AND fb.labeledAt <= :untilMs
        """
    )
    suspend fun queryLabeledBetween(sinceMs: Long, untilMs: Long): List<LabeledArticleScore>
}
