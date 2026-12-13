package dev.kettu.hyangsang.ui.viewmodel

import dev.kettu.hyangsang.data.local.entity.ArticleSummary
import dev.kettu.hyangsang.data.local.entity.ArticleSummaryWithFeed
import dev.kettu.hyangsang.data.local.entity.RssFeed
import org.junit.Assert.assertEquals
import org.junit.Test

class HeldArticlesTest {
    private val feed = RssFeed(id = 1, title = "Feed", url = "https://example.com/rss", category = "News")

    private fun article(id: Long, savedDate: String? = null) = ArticleSummaryWithFeed(
        article = ArticleSummary(
            id = id,
            feedId = 1,
            title = "Article $id",
            description = "",
            sourceUrl = "https://example.com/$id",
            pubDate = null,
            addedDate = "2026-12-13T10:00:00Z",
            lastReadDate = null,
            savedDate = savedDate
        ),
        feed = feed
    )

    private fun articles(vararg ids: Long) = ids.map { article(it) }

    private val HeldArticles.ids get() = articles.map { it.article.id }

    @Test
    fun `articles that come in during a refresh wait until it ends`() {
        val idle = HeldArticles.first(articles(1, 2), refreshing = false, showNewRequests = 0)
        val started = idle.next(articles(1, 2), refreshing = true, showNewRequests = 0)
        val fetched = started.next(articles(3, 1, 2), refreshing = true, showNewRequests = 0)
        assertEquals(listOf(1L, 2L), fetched.ids)
        assertEquals(1, fetched.newCount)

        val done = fetched.next(articles(4, 3, 1, 2), refreshing = false, showNewRequests = 0)
        assertEquals(listOf(4L, 3L, 1L, 2L), done.ids)
        assertEquals(0, done.newCount)
    }

    @Test
    fun `asking for the new articles shows them and holds the ones after`() {
        val held = HeldArticles.first(articles(1), refreshing = true, showNewRequests = 0)
            .next(articles(2, 1), refreshing = true, showNewRequests = 0)
        val shown = held.next(articles(2, 1), refreshing = true, showNewRequests = 1)
        assertEquals(listOf(2L, 1L), shown.ids)
        assertEquals(0, shown.newCount)

        val more = shown.next(articles(3, 2, 1), refreshing = true, showNewRequests = 1)
        assertEquals(listOf(2L, 1L), more.ids)
        assertEquals(1, more.newCount)
    }

    @Test
    fun `an empty list shows the first articles that come in, then holds`() {
        val empty = HeldArticles.first(emptyList(), refreshing = true, showNewRequests = 0)
        val first = empty.next(articles(1, 2), refreshing = true, showNewRequests = 0)
        assertEquals(listOf(1L, 2L), first.ids)

        val next = first.next(articles(3, 1, 2), refreshing = true, showNewRequests = 0)
        assertEquals(listOf(1L, 2L), next.ids)
        assertEquals(1, next.newCount)
    }

    @Test
    fun `held articles still update and can go away`() {
        val held = HeldArticles.first(articles(1, 2), refreshing = true, showNewRequests = 0)
        val saved = held.next(
            listOf(article(3), article(1, savedDate = "2026-12-13T11:00:00Z")),
            refreshing = true,
            showNewRequests = 0
        )
        assertEquals(listOf(1L), saved.ids)
        assertEquals("2026-12-13T11:00:00Z", saved.articles.single().article.savedDate)
        assertEquals(1, saved.newCount)
    }
}
