package me.ash.reader.domain.model.triage

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import me.ash.reader.domain.model.article.Article

/**
 * T1/T21 (SPEC-TRIAGE-v1) — per-article answer for one [UserCheck].
 * Cascades on deletion of either the article or the check.
 */
@Entity(
    tableName = "article_check_answer",
    primaryKeys = ["articleId", "checkId"],
    foreignKeys = [
        ForeignKey(
            entity = Article::class,
            parentColumns = ["id"],
            childColumns = ["articleId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = UserCheck::class,
            parentColumns = ["id"],
            childColumns = ["checkId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("articleId"),
        Index("checkId"),
    ],
)
data class ArticleCheckAnswer(
    @ColumnInfo
    val articleId: String,
    @ColumnInfo
    val checkId: Long,
    @ColumnInfo
    val applies: Double? = null,
    @ColumnInfo
    val value: Double,
    @ColumnInfo
    val choiceIndex: Int? = null,
    @ColumnInfo
    val questionFingerprint: String,
    @ColumnInfo
    val model: String,
    @ColumnInfo
    val checkedAt: Long,
)
