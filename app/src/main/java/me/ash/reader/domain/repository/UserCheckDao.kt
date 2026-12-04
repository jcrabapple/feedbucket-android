package me.ash.reader.domain.repository

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import me.ash.reader.domain.model.triage.ArticleCheckAnswer
import me.ash.reader.domain.model.triage.UserCheck

/**
 * T1/T20/T21 (SPEC-TRIAGE-v1) — DAO for user-defined checks and per-article answers.
 */
@Dao
interface UserCheckDao {

    @Query("SELECT * FROM user_check ORDER BY position ASC, id ASC")
    fun observeAllChecks(): Flow<List<UserCheck>>

    @Query("SELECT * FROM user_check ORDER BY position ASC, id ASC")
    suspend fun queryAllChecks(): List<UserCheck>

    @Query("SELECT * FROM user_check WHERE enabled = 1 ORDER BY position ASC, id ASC")
    suspend fun queryEnabledChecks(): List<UserCheck>

    @Query("SELECT * FROM user_check WHERE id = :id")
    suspend fun getCheckById(id: Long): UserCheck?

    @Query("SELECT COUNT(*) FROM user_check")
    suspend fun countChecks(): Int

    @Insert
    suspend fun insertCheck(check: UserCheck): Long

    @Update
    suspend fun updateCheck(check: UserCheck)

    @Query("DELETE FROM user_check WHERE id = :id")
    suspend fun deleteCheckById(id: Long)

    @Query("DELETE FROM article_check_answer WHERE checkId = :checkId")
    suspend fun deleteAnswersForCheck(checkId: Long)

    @Upsert
    suspend fun upsertAnswers(answers: List<ArticleCheckAnswer>)

    @Query("SELECT * FROM article_check_answer WHERE articleId = :articleId")
    suspend fun queryAnswersForArticle(articleId: String): List<ArticleCheckAnswer>

    @Query("SELECT * FROM article_check_answer WHERE articleId = :articleId")
    fun observeAnswersForArticle(articleId: String): Flow<List<ArticleCheckAnswer>>

    @Query("SELECT * FROM article_check_answer WHERE articleId IN (:articleIds)")
    suspend fun queryAnswersForArticles(articleIds: List<String>): List<ArticleCheckAnswer>
}
