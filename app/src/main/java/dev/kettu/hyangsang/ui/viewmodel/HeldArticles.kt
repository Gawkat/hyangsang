package dev.kettu.hyangsang.ui.viewmodel

import dev.kettu.hyangsang.data.local.entity.ArticleSummaryWithFeed

/**
 * Discover's list while feeds are being fetched. Articles that come in during a refresh wait,
 * counted in [newCount], so the list doesn't shift each time a feed finishes. They're shown
 * when the refresh ends or the user asks for them. The articles shown still update, such as
 * when one is saved or read.
 */
class HeldArticles internal constructor(
    // Every article the filter matches
    private val all: List<ArticleSummaryWithFeed>,
    // Ids of the articles shown, or null when all of them are
    private val shownIds: Set<Long>?,
    // How many times the user had asked for the new articles, to notice the next time
    private val showNewRequests: Int
) {
    val articles: List<ArticleSummaryWithFeed> =
        shownIds?.let { ids -> all.filter { it.article.id in ids } } ?: all

    val newCount: Int = shownIds?.let { ids -> all.count { it.article.id !in ids } } ?: 0

    /**
     * The list after the next change to [all], to whether feeds are being fetched, or to the
     * number of requests to show the new articles.
     */
    internal fun next(
        all: List<ArticleSummaryWithFeed>,
        refreshing: Boolean,
        showNewRequests: Int
    ): HeldArticles {
        val shownIds = when {
            !refreshing -> null
            showNewRequests != this.showNewRequests -> all.ids()
            this.shownIds != null -> this.shownIds
            // A refresh started, or the list was empty until now. An empty list isn't held, so
            // the first articles of a new filter or a first run show as soon as they come in
            else -> articles.ids()
        }
        return HeldArticles(all, shownIds, showNewRequests)
    }

    companion object {
        // The first list for a filter. Whatever it has is shown, as nothing has been shown yet
        internal fun first(
            all: List<ArticleSummaryWithFeed>,
            refreshing: Boolean,
            showNewRequests: Int
        ) = HeldArticles(all, if (refreshing) all.ids() else null, showNewRequests)

        private fun List<ArticleSummaryWithFeed>.ids(): Set<Long>? =
            if (isEmpty()) null else mapTo(HashSet()) { it.article.id }
    }
}
