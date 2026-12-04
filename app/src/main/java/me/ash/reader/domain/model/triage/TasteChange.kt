package me.ash.reader.domain.model.triage

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * T1/T19 (SPEC-TRIAGE-v1) — undoable / proposable weight change created by
 * a [TasteReview]. Mirrors Wave D's reversible ledger philosophy.
 *
 * [targetKind] = `"feed"` in v1; `"keyword"` is reserved for the deferred
 * AI Keywords extension seam (T26).
 */
@Entity(
    tableName = "taste_change",
    foreignKeys = [
        ForeignKey(
            entity = TasteReview::class,
            parentColumns = ["id"],
            childColumns = ["reviewId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("reviewId"),
        Index("targetId"),
        Index("status"),
    ],
)
data class TasteChange(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo
    val reviewId: Long,
    @ColumnInfo
    val targetKind: String,
    @ColumnInfo
    val targetId: String,
    @ColumnInfo
    val targetName: String,
    @ColumnInfo
    val fromWeight: Double,
    @ColumnInfo
    val toWeight: Double,
    @ColumnInfo
    val netVotes: Int,
    @ColumnInfo
    val status: String,
    @ColumnInfo
    val createdAt: Long,
) {
    companion object {
        const val TARGET_FEED = "feed"
        const val TARGET_KEYWORD = "keyword"

        const val STATUS_APPLIED = "applied"
        const val STATUS_PROPOSED = "proposed"
        const val STATUS_UNDONE = "undone"
        const val STATUS_DISMISSED = "dismissed"
    }
}
