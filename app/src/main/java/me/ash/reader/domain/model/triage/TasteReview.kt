package me.ash.reader.domain.model.triage

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * T1/T19 (SPEC-TRIAGE-v1) — record of one deterministic daily Taste Review
 * window (`sinceAt`..`untilAt`). Zero AI calls; runs in a single Room
 * transaction so the same votes are never reviewed twice.
 */
@Entity(
    tableName = "taste_review",
    indices = [Index("untilAt")],
)
data class TasteReview(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo
    val sinceAt: Long,
    @ColumnInfo
    val untilAt: Long,
    @ColumnInfo(defaultValue = "0")
    val voteCount: Int = 0,
    @ColumnInfo(defaultValue = "0")
    val labelCount: Int = 0,
    @ColumnInfo
    val agreementRate: Double? = null,
    @ColumnInfo
    val summary: String,
    @ColumnInfo
    val createdAt: Long,
)
