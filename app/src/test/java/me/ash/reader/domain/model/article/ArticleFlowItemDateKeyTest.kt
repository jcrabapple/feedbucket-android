package me.ash.reader.domain.model.article

import androidx.paging.PagingData
import androidx.paging.PagingDataEvent
import androidx.paging.PagingDataPresenter
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import me.ash.reader.domain.model.feed.Feed
import me.ash.reader.infrastructure.android.AndroidStringsHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * Regression test for `IllegalArgumentException: Key "Yesterday" was already used`
 * in `LazyColumn` when articles with non-monotonic dates (e.g. "For you" / score
 * sorts, `recentlyRead`, or `updated`) cause the same date label to appear more
 * than once.
 */
class ArticleFlowItemDateKeyTest {

    private fun articleWithFeed(id: String, timeMs: Long): ArticleWithFeed =
        ArticleWithFeed(
            article =
                Article(
                    id = id,
                    date = Date(timeMs),
                    title = "Title $id",
                    rawDescription = "Body",
                    shortDescription = "Short",
                    link = "https://example.com/$id",
                    feedId = "feed-1",
                    accountId = 1,
                ),
            feed =
                Feed(
                    id = "feed-1",
                    name = "Feed",
                    url = "https://example.com/feed.xml",
                    groupId = "group-1",
                    accountId = 1,
                ),
        )

    private fun collectSnapshot(pagingData: PagingData<ArticleFlowItem>): List<ArticleFlowItem> =
        runBlocking {
            val presenter =
                object : PagingDataPresenter<ArticleFlowItem>(mainContext = Dispatchers.Unconfined) {
                    override suspend fun presentPagingDataEvent(
                        event: PagingDataEvent<ArticleFlowItem>,
                    ) = Unit
                }
            presenter.collectFrom(pagingData)
            presenter.snapshot().items
        }

    @Test
    fun `interleaved Yesterday Today Yesterday headers have unique keys`() {
        val yesterday = 1_000L
        val today = 2_000L
        val helper = mock<AndroidStringsHelper>()
        whenever(helper.formatAsString(anyOrNull(), anyOrNull(), anyOrNull())).thenAnswer { inv ->
            val d = inv.arguments[0] as? Date ?: return@thenAnswer null
            val onlyHm = inv.arguments[1] as? Boolean ?: false
            if (onlyHm) "10:00"
            else if (d.time == yesterday) "Yesterday" else "Today"
        }

        val input =
            PagingData.from(
                listOf(
                    articleWithFeed("a1", yesterday),
                    articleWithFeed("a2", today),
                    articleWithFeed("a3", yesterday),
                )
            )

        val items = collectSnapshot(input.mapPagingFlowItem(helper, includeDateSeparators = true))
        val dateHeaders = items.filterIsInstance<ArticleFlowItem.Date>()
        assertEquals(3, dateHeaders.size)
        assertEquals(listOf("Yesterday", "Today", "Yesterday"), dateHeaders.map { it.date })

        val lazyKeys =
            items.map { item ->
                when (item) {
                    is ArticleFlowItem.Article -> item.articleWithFeed.article.id
                    is ArticleFlowItem.Date -> item.key
                }
            }
        assertEquals(lazyKeys.size, lazyKeys.toSet().size)
        assertNotEquals(dateHeaders[0].key, dateHeaders[2].key)
    }

    @Test
    fun `non-chronological sort omits date headers completely`() {
        val yesterday = 1_000L
        val today = 2_000L
        val helper = mock<AndroidStringsHelper>()
        whenever(helper.formatCompactDateOrTime(anyOrNull())).thenAnswer { inv ->
            val d = inv.arguments[0] as? Date ?: return@thenAnswer null
            if (d.time == yesterday) "Yesterday" else "10:00"
        }

        val input =
            PagingData.from(
                listOf(
                    articleWithFeed("a1", yesterday),
                    articleWithFeed("a2", today),
                    articleWithFeed("a3", yesterday),
                )
            )

        val items = collectSnapshot(input.mapPagingFlowItem(helper, includeDateSeparators = false))
        assertTrue(items.none { it is ArticleFlowItem.Date })
        assertEquals(3, items.size)
        val articles = items.filterIsInstance<ArticleFlowItem.Article>()
        assertEquals(listOf("Yesterday", "10:00", "Yesterday"), articles.map { it.articleWithFeed.article.dateString })
    }
}
