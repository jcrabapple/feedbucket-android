package me.ash.reader.domain.repository

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import me.ash.reader.domain.model.triage.TasteChange
import me.ash.reader.domain.model.triage.TasteReview

/**
 * T1/T19 (SPEC-TRIAGE-v1) — DAO for daily Taste Reviews and undoable weight changes.
 */
@Dao
interface TasteReviewDao {

    @Insert
    suspend fun insertReview(review: TasteReview): Long

    @Insert
    suspend fun insertChanges(changes: List<TasteChange>)

    @Query("SELECT * FROM taste_review ORDER BY untilAt DESC LIMIT 1")
    suspend fun queryLatestReview(): TasteReview?

    @Query("SELECT * FROM taste_review ORDER BY untilAt DESC LIMIT :limit")
    fun observeRecentReviews(limit: Int = 10): Flow<List<TasteReview>>

    @Query("SELECT * FROM taste_change WHERE status = 'proposed' ORDER BY createdAt DESC, id DESC")
    fun observeProposals(): Flow<List<TasteChange>>

    @Query("SELECT * FROM taste_change ORDER BY createdAt DESC, id DESC LIMIT :limit")
    fun observeChanges(limit: Int = 50): Flow<List<TasteChange>>

    @Query("SELECT * FROM taste_change WHERE id = :id")
    suspend fun getChangeById(id: Long): TasteChange?

    @Query("UPDATE taste_change SET status = :status WHERE id = :id")
    suspend fun updateChangeStatus(id: Long, status: String)

    @Query("UPDATE taste_change SET fromWeight = :fromWeight, status = :status WHERE id = :id")
    suspend fun updateChangeApplied(id: Long, fromWeight: Double, status: String)
}
