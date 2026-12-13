package dev.kettu.hyangsang.data.repository

import dev.kettu.hyangsang.data.defaults.DefaultData
import dev.kettu.hyangsang.data.defaults.DefaultFeed
import dev.kettu.hyangsang.data.local.dao.ArticleDao
import dev.kettu.hyangsang.data.local.dao.RssFeedDao
import dev.kettu.hyangsang.data.local.entity.Article
import dev.kettu.hyangsang.data.local.entity.RssFeed
import dev.kettu.hyangsang.network.HostLimiter
import dev.kettu.hyangsang.network.RssFeedService
import dev.kettu.hyangsang.parser.ArticleParser
import dev.kettu.hyangsang.parser.RssFeedParser
import dev.kettu.hyangsang.parser.parseToIso8601
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.net.UnknownHostException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

private val DEFAULT_FEED_REFRESH_RATE_LIMIT = 5.minutes
private val MAX_FEED_RETRY_DELAY = 1.days
private const val MAX_CONCURRENT_FEED_FETCHES = 6
private const val MAX_CONCURRENT_FETCHES_PER_HOST = 2

// How long after the last attempt a feed is fetched again. Each failure in a row doubles it, so a
// site that is down or blocking the app isn't asked again on every refresh
internal fun retryDelay(failedSyncs: Int): Duration =
    if (failedSyncs <= 0) {
        DEFAULT_FEED_REFRESH_RATE_LIMIT
    } else {
        (DEFAULT_FEED_REFRESH_RATE_LIMIT * (1 shl (failedSyncs - 1).coerceAtMost(16)))
            .coerceAtMost(MAX_FEED_RETRY_DELAY)
    }

// Rate limits on attempts rather than successes, so a broken feed isn't retried constantly. A
// forced refresh skips the wait for feeds that work, but not the backoff for failing ones: those
// are retried from their own menu
@OptIn(ExperimentalTime::class)
internal fun isDue(feed: RssFeed, now: Instant, forceRefresh: Boolean): Boolean {
    if (forceRefresh && feed.failedSyncs == 0) return true
    val lastAttempt = try {
        Instant.parse(feed.lastSyncAttempt ?: feed.lastSynced)
    } catch (_: Exception) {
        Instant.DISTANT_PAST
    }
    return now - lastAttempt >= retryDelay(feed.failedSyncs)
}

enum class FeedCheckError { UNREACHABLE, HTTP_ERROR, NOT_A_FEED, ALREADY_ADDED }

sealed interface FeedCheckResult {
    data class Valid(
        val url: String,
        val title: String?,
        val articleCount: Int
    ) : FeedCheckResult

    data class Invalid(val error: FeedCheckError, val httpCode: Int? = null) : FeedCheckResult
}

// How far the feed fetches running now have got, counting every refresh that overlaps
data class FeedRefreshProgress(val done: Int, val total: Int)

class RssFeedRepository(
    private val rssFeedDao: RssFeedDao,
    private val articleDao: ArticleDao,
    private val rssService: RssFeedService,
    // Resolved on each call, so added built-in feeds get names in the current app language
    private val resolveDefaultFeeds: (List<DefaultFeed>) -> List<RssFeed>,
    // Returns the given feeds whose built-in names need translating into the app language
    private val localizeFeeds: (List<RssFeed>) -> List<RssFeed> = { emptyList() },
    // Whether the internet can be reached now. Refreshes nobody asked for are skipped without it
    private val isOnline: () -> Boolean = { true }
) {
    val allFeeds: Flow<List<RssFeed>> = rssFeedDao.getAllFeeds()

    // Get all feeds grouped by category for the "Manage Feeds" screen
    val allFeedsByCategory: Flow<Map<String, List<RssFeed>>> =
        rssFeedDao.getAllFeeds().map { feeds ->
            feeds.groupBy { it.category }
        }

    // Built-in feeds added since the version in [seenVersion] that the user doesn't have
    fun newDefaultFeeds(seenVersion: Flow<Int>): Flow<List<DefaultFeed>> =
        combine(allFeeds, seenVersion) { feeds, seen ->
            DefaultData.feedsAddedSince(seen, feeds.mapTo(HashSet()) { it.url })
        }

    // Adds https:// when no scheme is given, since most people paste or type bare domains
    fun normalizeFeedUrl(input: String): String {
        val trimmed = input.trim()
        return if (trimmed.contains("://")) trimmed else "https://$trimmed"
    }

    // Fetches and parses the feed without saving anything, so the user can confirm it works
    suspend fun checkFeed(input: String): FeedCheckResult = withContext(Dispatchers.IO) {
        val url = normalizeFeedUrl(input)
        if (rssFeedDao.getFeedByUrl(url) != null) {
            return@withContext FeedCheckResult.Invalid(FeedCheckError.ALREADY_ADDED)
        }
        try {
            val response = rssService.getRssFeed(url)
            if (!response.isSuccessful) {
                response.errorBody()?.close()
                return@withContext FeedCheckResult.Invalid(
                    FeedCheckError.HTTP_ERROR,
                    response.code()
                )
            }
            val xmlString = response.body()?.string() ?: ""
            val items = try {
                RssFeedParser().parse(xmlString)
            } catch (_: Exception) {
                return@withContext FeedCheckResult.Invalid(FeedCheckError.NOT_A_FEED)
            }
            val title = Jsoup.parse(xmlString, "", Parser.xmlParser())
                .selectFirst("channel > title")
                ?.text()
                ?.let { Parser.unescapeEntities(it, false).trim() }
                ?.takeIf { it.isNotEmpty() }
            FeedCheckResult.Valid(url = url, title = title, articleCount = items.size)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            FeedCheckResult.Invalid(FeedCheckError.UNREACHABLE)
        }
    }

    // Inserts the feed and fetches it right away, so it has articles and a sync status
    suspend fun addFeed(url: String, title: String, category: String) {
        val feed = RssFeed(title = title, url = url, category = category)
        val id = rssFeedDao.insertFeed(feed)
        if (id != -1L) {
            hostLimiter.withPermit(url) { fetchAndSaveRss(feed.copy(id = id)) }
        }
    }

    suspend fun updateFeedDetails(feed: RssFeed, title: String, category: String) {
        rssFeedDao.updateFeedDetails(feed.id, title, category)
    }

    // Built-in category names and default titles are stored in the language they were added
    // in, so translate them after the app language changes
    suspend fun localizeDefaultNames() {
        localizeFeeds(rssFeedDao.getAllFeeds().first()).forEach { feed ->
            rssFeedDao.updateFeedDetails(feed.id, feed.title, feed.category)
        }
    }

    suspend fun countSavedArticles(feed: RssFeed): Int = articleDao.countSavedInFeed(feed.id)

    // Adds the built-in feeds the user picked and fetches them. Feeds already added are skipped
    suspend fun addDefaultFeeds(feeds: List<DefaultFeed>) {
        fetchConcurrently(insertDefaultFeeds(feeds))
    }

    // Adds the built-in feeds without fetching them, and returns the ones that weren't there yet
    suspend fun insertDefaultFeeds(feeds: List<DefaultFeed>): List<RssFeed> =
        resolveDefaultFeeds(feeds).mapNotNull { feed ->
            val id = rssFeedDao.insertFeed(feed)
            if (id != -1L) feed.copy(id = id) else null
        }

    // Toggle feed status
    suspend fun toggleFeed(feed: RssFeed) {
        rssFeedDao.setEnabled(feed.id, !feed.isEnabled)
    }

    suspend fun setFeedsEnabled(feeds: List<RssFeed>, enabled: Boolean) {
        rssFeedDao.setEnabledForIds(feeds.map { it.id }, enabled)
    }

    // Sets each feed back to the state it has in [feeds], such as before a category was turned off
    suspend fun restoreEnabledStates(feeds: List<RssFeed>) {
        val (enabled, disabled) = feeds.partition { it.isEnabled }
        rssFeedDao.setEnabledStates(enabled.map { it.id }, disabled.map { it.id })
    }

    suspend fun renameCategory(oldName: String, newName: String) {
        rssFeedDao.renameCategory(oldName, newName)
    }

    // Fetches the given feeds now, regardless of when they were last updated. Returns the number
    // of new articles for each feed, or null for the ones that failed
    suspend fun refreshFeeds(feeds: List<RssFeed>): List<Int?> = fetchConcurrently(feeds)

    // Only one refresh runs at a time, so a background sync and the refresh on app start don't
    // both fetch a feed before either has recorded the attempt
    private val refreshMutex = Mutex()

    // Only fetch for enabled feeds. Without a connection, only a refresh the user asked for runs:
    // the app start or a background sync would otherwise mark every feed as failed, such as when
    // the system starts the app in the background with its network blocked
    @OptIn(ExperimentalTime::class)
    suspend fun refreshEnabledFeeds(forceRefresh: Boolean = false) = refreshMutex.withLock {
        if (!forceRefresh && !isOnline()) return@withLock emptyList()
        val enabledFeeds = rssFeedDao.getEnabledFeeds().first()
        val now = Clock.System.now()

        fetchConcurrently(enabledFeeds.filter { isDue(it, now, forceRefresh) })
    }

    private val _refreshProgress = MutableStateFlow<FeedRefreshProgress?>(null)

    // Null while no feed is being fetched
    val refreshProgress: StateFlow<FeedRefreshProgress?> = _refreshProgress.asStateFlow()

    // Shared by every refresh, so overlapping refreshes don't add up to a burst on one site
    private val hostLimiter = HostLimiter(MAX_CONCURRENT_FETCHES_PER_HOST)

    // Fetches feeds in parallel; each fetch records its own failure, so one bad feed doesn't
    // cancel the rest. The cap bounds how many feed bodies are downloaded and parsed at once.
    // The host's permit is taken first, so feeds waiting for a busy site don't hold up the others
    private suspend fun fetchConcurrently(feeds: List<RssFeed>): List<Int?> {
        if (feeds.isEmpty()) return emptyList()
        val semaphore = Semaphore(MAX_CONCURRENT_FEED_FETCHES)
        _refreshProgress.update { p ->
            p?.copy(total = p.total + feeds.size) ?: FeedRefreshProgress(0, feeds.size)
        }
        return coroutineScope {
            feeds.map { feed ->
                async {
                    try {
                        hostLimiter.withPermit(feed.url) {
                            semaphore.withPermit { fetchAndSaveRss(feed) }
                        }
                    } finally {
                        // Cleared once every running fetch is done, so the next refresh counts
                        // from zero
                        _refreshProgress.update { p ->
                            p?.copy(done = p.done + 1)?.takeIf { it.done < it.total }
                        }
                    }
                }
            }.awaitAll()
        }
    }

    suspend fun deleteFeed(feed: RssFeed) {
        rssFeedDao.deleteFeed(feed)
    }

    // Returns the number of new articles, or null when the fetch failed
    @OptIn(ExperimentalTime::class)
    suspend fun fetchAndSaveRss(feed: RssFeed): Int? {
        return withContext(Dispatchers.IO) {
            val attemptTime = Clock.System.now().toString()
            try {
                val response = rssService.getRssFeed(feed.url)
                if (response.isSuccessful) {
                    val xmlString = response.body()?.string() ?: ""
                    val items = RssFeedParser().parse(xmlString)

                    val articles = items
                        .filter { it.title.isNotEmpty() && it.link.isNotEmpty() }
                        .mapNotNull { item ->
                            val url = ArticleParser.articleUrl(item.link) ?: return@mapNotNull null
                            // Clean title and description from HTML tags and entities
                            Article(
                                title = Parser.unescapeEntities(item.title, false),
                                description = Jsoup.parse(item.description).text(),
                                sourceUrl = url,
                                feedId = feed.id,
                                pubDate = parseToIso8601(item.pubDate)
                            )
                        }
                    val newCount = articleDao.insertArticles(articles).count { it != -1L }

                    rssFeedDao.markSyncSucceeded(feed.id, attemptTime)
                    newCount
                } else {
                    response.errorBody()?.close()
                    rssFeedDao.markSyncFailed(
                        feed.id,
                        attemptTime,
                        "HTTP ${response.code()}",
                        counted = true
                    )
                    null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
                rssFeedDao.markSyncFailed(
                    feed.id,
                    attemptTime,
                    e.message ?: e::class.simpleName ?: "Unknown error",
                    // Without a connection the name doesn't resolve, and the site never saw the
                    // request. Backing off for it would leave feeds stale long after reconnecting
                    counted = e !is UnknownHostException
                )
                null
            }
        }
    }
}
