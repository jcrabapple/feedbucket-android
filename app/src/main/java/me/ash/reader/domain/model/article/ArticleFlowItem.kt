package me.ash.reader.domain.model.article

import androidx.paging.PagingData
import androidx.paging.insertSeparators
import androidx.paging.map
import me.ash.reader.infrastructure.android.AndroidStringsHelper

/**
 * Provide paginated and inserted separator data types for article list view.
 *
 * @see me.ash.reader.ui.page.home.flow.ArticleList
 */
sealed class ArticleFlowItem {

    /**
     * The [Article] item.
     *
     * @see me.ash.reader.ui.page.home.flow.ArticleItem
     */
    class Article(val articleWithFeed: ArticleWithFeed) : ArticleFlowItem()

    /**
     * The feed publication date separator between [Article] items.
     *
     * [key] is guaranteed unique per separator position so non-monotonic date
     * orders (e.g. `recentlyRead`, `updated`, or out-of-order feed timestamps)
     * never collide in Compose `LazyColumn`.
     *
     * @see me.ash.reader.ui.page.home.flow.StickyHeader
     */
    class Date(
        val date: String,
        val showSpacer: Boolean,
        val key: String = date,
    ) : ArticleFlowItem()
}

/**
 * Mapping [ArticleWithFeed] list to [ArticleFlowItem] list.
 *
 * Pass [includeDateSeparators] = `false` for non-chronological sort orders
 * (such as "For you", Signal, Facts, or Least Hype) where interleaved date
 * headers would fragment the list.
 */
fun PagingData<ArticleWithFeed>.mapPagingFlowItem(
    androidStringsHelper: AndroidStringsHelper,
    includeDateSeparators: Boolean = true,
): PagingData<ArticleFlowItem> {
    if (!includeDateSeparators) {
        return map<ArticleWithFeed, ArticleFlowItem> {
            ArticleFlowItem.Article(it.apply {
                article.dateString = androidStringsHelper.formatCompactDateOrTime(article.date)
            })
        }
    }
    return map {
        ArticleFlowItem.Article(it.apply {
            article.dateString = androidStringsHelper.formatAsString(
                date = article.date,
                onlyHourMinute = true,
            )
        })
    }.insertSeparators { before, after ->
        val beforeDate =
            androidStringsHelper.formatAsString(before?.articleWithFeed?.article?.date)
        val afterDate =
            androidStringsHelper.formatAsString(after?.articleWithFeed?.article?.date)
        if (beforeDate != afterDate && after != null) {
            afterDate?.let {
                ArticleFlowItem.Date(
                    date = it,
                    showSpacer = beforeDate != null,
                    key = dateSeparatorKey(it, after.articleWithFeed.article.id),
                )
            }
        } else {
            null
        }
    }
}

internal fun dateSeparatorKey(dateLabel: String, followingArticleId: String): String =
    "date_${dateLabel}_$followingArticleId"
