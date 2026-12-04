package me.ash.reader.domain.model.triage

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import me.ash.reader.domain.model.article.Article

/**
 * T1/T23/T25 (SPEC-TRIAGE-v1) — non-destructive article-to-story membership.
 * [userSplit] = true restores an article as a standalone card without
 * deleting the story or affecting other members.
 */
@Entity(
    tableName = "article_story",
    foreignKeys = [
        ForeignKey(
            entity = Article::class,
            parentColumns = ["id"],
            childColumns = ["articleId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = Story::class,
            parentColumns = ["id"],
            childColumns = ["storyId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("articleId"),
        Index("storyId"),
    ],
)
data class ArticleStory(
    @PrimaryKey
    val articleId: String,
    @ColumnInfo
    val storyId: Long,
    @ColumnInfo
    val matchKind: String,
    @ColumnInfo
    val sameConfidence: Double? = null,
    @ColumnInfo
    val joinedAt: Long,
    @ColumnInfo(defaultValue = "0")
    val userSplit: Boolean = false,
) {
    companion object {
        const val MATCH_SEED = "seed"
        const val MATCH_URL = "url"
        const val MATCH_JEV = "jev"
        const val MATCH_FALLBACK = "fallback"
    }
}
