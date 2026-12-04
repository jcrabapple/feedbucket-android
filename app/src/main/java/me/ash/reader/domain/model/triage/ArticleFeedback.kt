package me.ash.reader.domain.model.triage

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import me.ash.reader.domain.model.article.Article

/**
 * T1/T17 (SPEC-TRIAGE-v1) — user feedback votes and score agreement labels
 * for one article. Feeds both live `taste_examples` (T18) and deterministic
 * daily Taste Reviews (T19). Cascades on article deletion.
 */
@Entity(
    tableName = "article_feedback",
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
        Index("votedAt"),
        Index("labeledAt"),
    ],
)
data class ArticleFeedback(
    @PrimaryKey
    val articleId: String,
    @ColumnInfo(defaultValue = "0")
    val vote: Int = 0,
    @ColumnInfo
    val voteReason: String? = null,
    @ColumnInfo
    val votedAt: Long? = null,
    @ColumnInfo(defaultValue = "")
    val labels: String = "",
    @ColumnInfo
    val labeledAt: Long? = null,
) {
    companion object {
        const val VOTE_DOWN = -1
        const val VOTE_NONE = 0
        const val VOTE_UP = 1

        const val REASON_TOPIC = "topic"
        const val REASON_SOURCE = "source"
        const val REASON_CLICKBAIT = "clickbait"

        const val LABEL_SIGNAL = "signal"
        const val LABEL_FACTS = "facts"
        const val LABEL_HYPE = "hype"
    }
}
