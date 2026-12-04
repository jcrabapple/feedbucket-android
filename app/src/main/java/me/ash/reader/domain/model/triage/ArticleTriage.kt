package me.ash.reader.domain.model.triage

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import me.ash.reader.domain.model.article.Article

/**
 * T1/T7/T8 (SPEC-TRIAGE-v1) — per-article Gate & Signal/Facts/Hype triage state.
 *
 * Stored separately from `article` so writing triage results never touches
 * `rawDescription`, `fullContent`, `originalContent`, `isUpdated`, or
 * `stateVersion` (Wave E/F/G & S18a/S25a invariants). Cascades on article
 * deletion.
 *
 * Continuous `worth` (0..1) allows instant zero-cost local re-thresholding
 * whenever the user moves the Gate threshold slider or toggles `feed.alwaysShow`.
 */
@Entity(
    tableName = "article_triage",
    foreignKeys = [
        ForeignKey(
            entity = Article::class,
            parentColumns = ["id"],
            childColumns = ["articleId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("articleId"),
        Index("status"),
    ],
)
data class ArticleTriage(
    @PrimaryKey
    val articleId: String,
    @ColumnInfo(defaultValue = "'pending'")
    val status: String = STATUS_PENDING,
    @ColumnInfo
    val gateReason: String? = null,
    @ColumnInfo
    val worth: Double? = null,
    @ColumnInfo
    val signal: Double? = null,
    @ColumnInfo
    val facts: Double? = null,
    @ColumnInfo
    val hype: Double? = null,
    @ColumnInfo
    val model: String? = null,
    @ColumnInfo
    val engine: String? = null,
    @ColumnInfo
    val triagedAt: Long? = null,
    @ColumnInfo(defaultValue = "0")
    val retryCount: Int = 0,
    @ColumnInfo
    val nextRetryAt: Long? = null,
    @ColumnInfo
    val errorMessage: String? = null,
) {
    companion object {
        const val STATUS_PENDING = "pending"
        const val STATUS_DONE = "done"
        const val STATUS_SKIPPED = "skipped"
        const val STATUS_FAILED = "failed"

        const val REASON_WORTH = "worth"
        const val REASON_EMPTY = "empty"
        const val REASON_ALWAYS_SHOW = "always_show"
        const val REASON_BUDGET = "budget"
        const val REASON_MUTED = "muted"
        const val REASON_DISABLED = "disabled"

        const val ENGINE_JEV = "jev"
        const val ENGINE_FALLBACK = "fallback"
    }
}
