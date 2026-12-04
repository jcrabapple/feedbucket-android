package me.ash.reader.domain.repository

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import me.ash.reader.domain.model.triage.AiCallLog

data class StageCostSummary(
    val stage: String,
    val callCount: Int,
    val tokensIn: Long,
    val tokensOut: Long,
    val costUsd: Double,
)

data class ModelCostSummary(
    val model: String,
    val kind: String,
    val callCount: Int,
    val tokensIn: Long,
    val tokensOut: Long,
    val costUsd: Double,
)

/**
 * T1/T4 (SPEC-TRIAGE-v1) — DAO for the unified AI & Jev call cost ledger.
 */
@Dao
interface AiCallLogDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(call: AiCallLog): Long

    @Query("SELECT COALESCE(SUM(costUsd), 0.0) FROM ai_call_log WHERE createdAt >= :startMs AND createdAt < :endMs")
    suspend fun sumCostBetween(startMs: Long, endMs: Long): Double

    @Query("SELECT COALESCE(SUM(costUsd), 0.0) FROM ai_call_log WHERE createdAt >= :startMs")
    fun observeCostSince(startMs: Long): Flow<Double>

    @Query("SELECT COUNT(*) FROM ai_call_log WHERE stage = :stage AND createdAt >= :sinceMs")
    suspend fun countCallsForStageSince(stage: String, sinceMs: Long): Int

    @Query(
        """
        SELECT stage,
               COUNT(*) AS callCount,
               COALESCE(SUM(tokensIn), 0) AS tokensIn,
               COALESCE(SUM(tokensOut), 0) AS tokensOut,
               COALESCE(SUM(costUsd), 0.0) AS costUsd
        FROM ai_call_log
        WHERE createdAt >= :sinceMs
        GROUP BY stage
        ORDER BY costUsd DESC, callCount DESC
        """
    )
    suspend fun queryStageSummariesSince(sinceMs: Long): List<StageCostSummary>

    @Query(
        """
        SELECT model,
               kind,
               COUNT(*) AS callCount,
               COALESCE(SUM(tokensIn), 0) AS tokensIn,
               COALESCE(SUM(tokensOut), 0) AS tokensOut,
               COALESCE(SUM(costUsd), 0.0) AS costUsd
        FROM ai_call_log
        WHERE createdAt >= :sinceMs
        GROUP BY model, kind
        ORDER BY costUsd DESC, callCount DESC
        """
    )
    suspend fun queryModelSummariesSince(sinceMs: Long): List<ModelCostSummary>

    @Query("SELECT MIN(createdAt) FROM ai_call_log")
    suspend fun earliestCallAt(): Long?

    @Query("SELECT * FROM ai_call_log WHERE createdAt >= :sinceMs ORDER BY createdAt DESC LIMIT :limit")
    suspend fun queryRecent(sinceMs: Long, limit: Int = 100): List<AiCallLog>
}
