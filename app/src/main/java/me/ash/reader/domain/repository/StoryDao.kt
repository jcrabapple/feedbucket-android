package me.ash.reader.domain.repository

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import me.ash.reader.domain.model.triage.ArticleStory
import me.ash.reader.domain.model.triage.Story

data class StoryMemberRow(
    val articleId: String,
    val storyId: Long,
    val title: String,
    val link: String,
    val feedId: String,
    val feedName: String,
    val publishedAt: Long,
    val isUnread: Boolean,
    val matchKind: String,
    val sameConfidence: Double?,
    val joinedAt: Long,
    val userSplit: Boolean,
)

/**
 * T1/T23/T24/T25 (SPEC-TRIAGE-v1) — DAO for non-destructive Story clustering.
 */
@Dao
interface StoryDao {

    @Insert
    suspend fun insertStory(story: Story): Long

    @Query("UPDATE story SET updatedAt = :updatedAt WHERE id = :storyId")
    suspend fun touchStory(storyId: Long, updatedAt: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertArticleStory(membership: ArticleStory)

    @Query("SELECT * FROM article_story WHERE articleId = :articleId")
    suspend fun getMembership(articleId: String): ArticleStory?

    @Query("SELECT * FROM article_story WHERE articleId = :articleId")
    fun observeMembership(articleId: String): Flow<ArticleStory?>

    @Query("SELECT * FROM article_story WHERE articleId IN (:articleIds)")
    suspend fun queryMemberships(articleIds: List<String>): List<ArticleStory>

    @Query("UPDATE article_story SET userSplit = :userSplit WHERE articleId = :articleId")
    suspend fun setUserSplit(articleId: String, userSplit: Boolean)

    @Query(
        """
        SELECT ast.articleId AS articleId,
               ast.storyId AS storyId,
               a.title AS title,
               a.link AS link,
               f.id AS feedId,
               f.name AS feedName,
               COALESCE(a.publishedAt, a.date) AS publishedAt,
               a.isUnread AS isUnread,
               ast.matchKind AS matchKind,
               ast.sameConfidence AS sameConfidence,
               ast.joinedAt AS joinedAt,
               ast.userSplit AS userSplit
        FROM article_story ast
        INNER JOIN article a ON a.id = ast.articleId
        INNER JOIN feed f ON f.id = a.feedId
        WHERE ast.storyId = :storyId
          AND ast.userSplit = 0
        ORDER BY COALESCE(a.publishedAt, a.date) ASC, a.rowid ASC
        """
    )
    suspend fun queryActiveMembers(storyId: Long): List<StoryMemberRow>

    @Query(
        """
        SELECT ast.articleId FROM article_story ast
        WHERE ast.storyId = :storyId AND ast.userSplit = 0
        """
    )
    suspend fun queryActiveMemberIds(storyId: Long): List<String>
}
