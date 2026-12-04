package me.ash.reader.domain.model.triage

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * T1/T4 (SPEC-TRIAGE-v1) — unified AI & Jev call cost ledger (schema v12).
 *
 * Keyed by OpenRouter's generation ID (or a client-generated UUID when a
 * provider omits one) so replaying a completed call never double-counts spend.
 * Intentionally carries NO foreign key on [articleId] so pruning/deleting
 * archived articles never erases monthly spend history.
 */
@Entity(
    tableName = "ai_call_log",
    indices = [
        Index("articleId"),
        Index("createdAt"),
    ],
)
data class AiCallLog(
    @PrimaryKey
    val id: String,
    @ColumnInfo
    val stage: String,
    @ColumnInfo
    val articleId: String? = null,
    @ColumnInfo
    val kind: String,
    @ColumnInfo
    val model: String,
    @ColumnInfo(defaultValue = "0")
    val tokensIn: Int = 0,
    @ColumnInfo(defaultValue = "0")
    val tokensOut: Int = 0,
    @ColumnInfo(defaultValue = "0.0")
    val costUsd: Double = 0.0,
    @ColumnInfo
    val createdAt: Long,
) {
    companion object {
        const val STAGE_SUMMARY = "summary"
        const val STAGE_TRIAGE = "triage"
        const val STAGE_DEDUPE = "dedupe"
        const val STAGE_CHECK_PREVIEW = "check_preview"

        const val KIND_JEV = "jev"
        const val KIND_CHAT = "chat"
    }
}
