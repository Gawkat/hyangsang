package dev.kettu.hyangsang.ui.reader

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.kettu.hyangsang.playback.SpeechItem
import dev.kettu.hyangsang.playback.SpeechPlayback
import dev.kettu.hyangsang.playback.SpeechSource
import dev.kettu.hyangsang.ui.components.sourceLabel
import dev.kettu.hyangsang.R
import dev.kettu.hyangsang.data.defaults.DefaultCategory
import dev.kettu.hyangsang.data.defaults.DefaultSource
import dev.kettu.hyangsang.data.local.dao.DictionaryWithSenses
import dev.kettu.hyangsang.data.local.entity.Article
import dev.kettu.hyangsang.data.local.entity.ArticleWithFeed
import dev.kettu.hyangsang.data.local.entity.RssFeed
import dev.kettu.hyangsang.data.prefs.ReaderSettings
import dev.kettu.hyangsang.data.repository.ContentRefresh
import dev.kettu.hyangsang.data.repository.DownloadFailure
import dev.kettu.hyangsang.data.repository.LookupContext
import dev.kettu.hyangsang.parser.ContentBlock
import dev.kettu.hyangsang.ui.components.SourceInfoSheet
import dev.kettu.hyangsang.ui.components.displayTitle
import dev.kettu.hyangsang.ui.settings.openInBrowser
import dev.kettu.hyangsang.ui.theme.HyangsangTheme
import dev.kettu.hyangsang.ui.viewmodel.DictionaryViewModel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

// How long the list has to rest before its position is stored
private const val SAVE_POSITION_DELAY_MILLIS = 500L

@Composable
fun ReaderScreen(
    articleWithFeed: ArticleWithFeed,
    onBackClick: () -> Unit,
    dictionaryViewModel: DictionaryViewModel,
    readerSettings: ReaderSettings,
    onReaderSettingsChange: (ReaderSettings) -> Unit,
    currentTheme: String,
    onThemeChange: (String) -> Unit,
    onSaveToggle: (saved: Boolean) -> Unit,
    onMoreTextSettingsClick: () -> Unit,
    isRefreshing: Boolean,
    refreshResult: ContentRefresh?,
    onRefreshClick: () -> Unit,
    onRefreshResultShown: () -> Unit,
    downloadFailure: DownloadFailure?,
    onRetryDownloadClick: () -> Unit,
    onPositionChange: (blockIndex: Int, progress: Float) -> Unit,
    onEndOfArticle: (blockIndex: Int) -> Unit,
    modifier: Modifier = Modifier,
    collectLookupReports: Boolean = false,
    speechPlayback: SpeechPlayback? = null,
    // Dismisses the listen bar's hint about long-pressing a sentence; null once it has been
    onReadFromHintDone: (() -> Unit)? = null
) {
    val lookupResult by dictionaryViewModel.lookupResult.collectAsState()
    val isLookingUp by dictionaryViewModel.isLookingUp.collectAsState()
    val context = LocalContext.current
    val feedCategory = remember(articleWithFeed.feed?.category) {
        articleWithFeed.feed?.let { DefaultCategory.byLabel(context)[it.category] }
    }

    ReaderContent(
        articleWithFeed = articleWithFeed,
        onBackClick = onBackClick,
        lookupResult = lookupResult,
        isLookingUp = isLookingUp,
        onLookupWord = { word, sentence ->
            dictionaryViewModel.lookupWord(word, LookupContext(sentence, feedCategory))
        },
        onClearLookup = { dictionaryViewModel.clearLookup() },
        onReportLookup = if (collectLookupReports) {
            { shown, picked, note ->
                dictionaryViewModel.reportLookup(
                    shown, picked, note, articleWithFeed.article.sourceUrl.orEmpty()
                )
                Toast.makeText(context, R.string.lookup_report_saved, Toast.LENGTH_SHORT).show()
            }
        } else {
            null
        },
        readerSettings = readerSettings,
        onReaderSettingsChange = onReaderSettingsChange,
        currentTheme = currentTheme,
        onThemeChange = onThemeChange,
        onSaveToggle = onSaveToggle,
        onMoreTextSettingsClick = onMoreTextSettingsClick,
        isRefreshing = isRefreshing,
        refreshResult = refreshResult,
        onRefreshClick = onRefreshClick,
        onRefreshResultShown = onRefreshResultShown,
        downloadFailure = downloadFailure,
        onRetryDownloadClick = onRetryDownloadClick,
        onPositionChange = onPositionChange,
        onEndOfArticle = onEndOfArticle,
        modifier = modifier,
        speechPlayback = speechPlayback,
        onReadFromHintDone = onReadFromHintDone
    )
}

@OptIn(ExperimentalMaterial3Api::class, FlowPreview::class)
@Composable
fun ReaderContent(
    articleWithFeed: ArticleWithFeed,
    onBackClick: () -> Unit,
    lookupResult: Map<String, List<DictionaryWithSenses>>,
    isLookingUp: Boolean,
    onLookupWord: (word: String, sentence: String) -> Unit,
    onClearLookup: () -> Unit,
    readerSettings: ReaderSettings,
    onReaderSettingsChange: (ReaderSettings) -> Unit,
    currentTheme: String,
    onThemeChange: (String) -> Unit,
    onSaveToggle: (saved: Boolean) -> Unit,
    onMoreTextSettingsClick: () -> Unit,
    isRefreshing: Boolean,
    refreshResult: ContentRefresh?,
    onRefreshClick: () -> Unit,
    onRefreshResultShown: () -> Unit,
    downloadFailure: DownloadFailure?,
    onRetryDownloadClick: () -> Unit,
    onPositionChange: (blockIndex: Int, progress: Float) -> Unit,
    onEndOfArticle: (blockIndex: Int) -> Unit,
    modifier: Modifier = Modifier,
    onReportLookup: ((shown: DictionaryWithSenses?, picked: DictionaryWithSenses?, note: String) -> Unit)? = null,
    speechPlayback: SpeechPlayback? = null,
    // Dismisses the listen bar's hint about long-pressing a sentence; null once it has been
    onReadFromHintDone: (() -> Unit)? = null
) {
    val article = articleWithFeed.article
    val contentBlocks = article.content.orEmpty()
    val scrollBehavior =
        TopAppBarDefaults.enterAlwaysScrollBehavior(rememberTopAppBarState())
    // Opened where the reader left it. The header is the first item, so a block is one further
    val listState = rememberSaveable(article.id, saver = LazyListState.Saver) {
        LazyListState(firstVisibleItemIndex = if (article.blockIndex > 0) article.blockIndex + 1 else 0)
    }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val resources = LocalResources.current
    // A reload with new content drops the selection
    val lookup = rememberWordLookup(listState, onLookupWord, resetKey = contentBlocks)
    var showTextSheet by rememberSaveable { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var showSourceInfo by rememberSaveable { mutableStateOf(false) }
    val source = remember(articleWithFeed.feed?.url) {
        articleWithFeed.feed?.let { DefaultSource.forUrl(it.url) }
    }
    val snackbarHostState = remember { SnackbarHostState() }
    // The article snapshot doesn't update, so the saved state is tracked locally
    var isSaved by rememberSaveable(article.id) { mutableStateOf(article.savedDate != null) }
    val showTitleInBar by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
    val layout = readerLayout(readerSettings)
    val firstVisibleBlock by remember {
        derivedStateOf { (listState.firstVisibleItemIndex - 1).coerceAtLeast(0) }
    }
    val scrollMeasure = remember(contentBlocks) { ScrollMeasure(contentBlocks, firstBlockItem = 1) }
    // How far through the article the screen is. Null until the list is laid out, and for an
    // article without content, which has nothing to read through
    val progress by remember(listState, scrollMeasure) {
        derivedStateOf {
            if (contentBlocks.isEmpty()) null else scrollMeasure.progress(listState.layoutInfo)
        }
    }
    val currentOnPositionChange by rememberUpdatedState(onPositionChange)

    // Reading aloud, with the sentence being read highlighted. The playback outlives the screen,
    // so this article may already be being read when it opens
    val speechState = speechPlayback?.state?.collectAsState()?.value
    val speechSource = SpeechSource.Article(article.id)
    val listening = speechState?.source == speechSource
    val speech = if (listening) speechState else null
    val sourceName = sourceLabel(articleWithFeed.feed, article.sourceUrl)
    // Gets this article ready to read aloud from fromBlock, unless it's already being read
    fun openSpeech(playback: SpeechPlayback, fromBlock: Int) = playback.open(
        SpeechItem(
            source = speechSource,
            title = displayTitle(article.title, article.sourceUrl),
            subtitle = sourceName,
            blocks = contentBlocks
        ),
        fromBlock = fromBlock,
        rate = readerSettings.speechRate,
        voice = readerSettings.speechVoice
    )
    LaunchedEffect(listening, readerSettings.speechRate, readerSettings.speechVoice) {
        if (listening) {
            speechPlayback?.setRate(readerSettings.speechRate)
            speechPlayback?.setVoice(readerSettings.speechVoice)
        }
    }
    // A reload with other content leaves nothing to follow along with
    LaunchedEffect(listening, contentBlocks) {
        if (listening && speechPlayback?.isReading(speechSource, contentBlocks) == false) {
            speechPlayback.close()
        }
    }
    // Keeps the sentence being read on screen
    val spokenBlock = speech?.current?.blockIndex
    LaunchedEffect(spokenBlock) {
        if (spokenBlock == null || speech?.isPlaying != true) return@LaunchedEffect
        val item = spokenBlock + 1 // The header is the first item
        val info = listState.layoutInfo
        val visible = info.visibleItemsInfo.firstOrNull { it.index == item }
        if (visible == null || visible.offset + visible.size > info.viewportEndOffset) {
            listState.animateScrollToItem(item)
        }
    }
    // A word looked up while listening is a moment to stop and read
    PauseForLookup(lookup, listening, speechPlayback)

    // Stored once the list rests, and when the reader closes before it has
    LaunchedEffect(listState, scrollMeasure) {
        snapshotFlow { progress?.let { firstVisibleBlock to it } }
            .filterNotNull()
            .distinctUntilChanged()
            .debounce(SAVE_POSITION_DELAY_MILLIS)
            .collect { (block, fraction) -> currentOnPositionChange(block, fraction) }
    }
    DisposableEffect(listState, scrollMeasure) {
        onDispose { progress?.let { currentOnPositionChange(firstVisibleBlock, it) } }
    }
    LaunchedEffect(listState, scrollMeasure) {
        snapshotFlow { progress == 1f }
            .filter { it }
            .collect { onEndOfArticle(firstVisibleBlock) }
    }

    LaunchedEffect(refreshResult) {
        val message = when (refreshResult) {
            ContentRefresh.Updated -> R.string.article_reloaded
            ContentRefresh.Unchanged -> R.string.article_reload_unchanged
            ContentRefresh.Failed -> R.string.article_reload_failed
            null -> return@LaunchedEffect
        }
        // Launched outside this effect, which clearing the result below restarts
        scope.launch { snackbarHostState.showSnackbar(resources.getString(message)) }
        onRefreshResultShown()
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        AnimatedVisibility(
                            visible = showTitleInBar,
                            enter = fadeIn(),
                            exit = fadeOut()
                        ) {
                            Text(
                                text = displayTitle(article.title, article.sourceUrl),
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBackClick) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.back_button)
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = {
                            isSaved = !isSaved
                            onSaveToggle(isSaved)
                        }) {
                            Icon(
                                imageVector = if (isSaved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                                contentDescription = stringResource(
                                    if (isSaved) R.string.unsave_article else R.string.save_article
                                ),
                                tint = if (isSaved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { showTextSheet = true }) {
                            Icon(
                                Icons.Outlined.FormatSize,
                                contentDescription = stringResource(R.string.text_layout_title)
                            )
                        }
                        // Material's top app bar fits three actions; the rest go in the overflow menu.
                        // Pasted text has nothing to open or reload, and no feed to describe
                        val sourceUrl = article.sourceUrl
                        if (sourceUrl != null || (speechPlayback != null && contentBlocks.isNotEmpty())) Box {
                            IconButton(onClick = { showMenu = true }) {
                                Icon(
                                    Icons.Filled.MoreVert,
                                    contentDescription = stringResource(R.string.more_options)
                                )
                            }
                            DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                                if (speechPlayback != null && contentBlocks.isNotEmpty()) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.listen)) },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.Headphones, contentDescription = null)
                                        },
                                        enabled = !listening,
                                        onClick = {
                                            showMenu = false
                                            openSpeech(speechPlayback, fromBlock = firstVisibleBlock)
                                            speechPlayback.play()
                                        }
                                    )
                                }
                                if (sourceUrl != null) DropdownMenuItem(
                                    text = { Text(stringResource(R.string.open_in_browser_button)) },
                                    leadingIcon = {
                                        Icon(
                                            Icons.AutoMirrored.Filled.OpenInNew,
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        showMenu = false
                                        openInBrowser(context, sourceUrl)
                                    }
                                )
                                if (sourceUrl != null) DropdownMenuItem(
                                    text = { Text(stringResource(R.string.reload_article)) },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Refresh, contentDescription = null)
                                    },
                                    enabled = !isRefreshing,
                                    onClick = {
                                        showMenu = false
                                        onRefreshClick()
                                    }
                                )
                                // The source name in the article header looks up words, so its
                                // description is here
                                if (source != null) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.about_source)) },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.Info, contentDescription = null)
                                        },
                                        onClick = {
                                            showMenu = false
                                            showSourceInfo = true
                                        }
                                    )
                                }
                            }
                        }
                    },
                    scrollBehavior = scrollBehavior
                )
                if (contentBlocks.isNotEmpty()) {
                    LinearProgressIndicator(
                        progress = { progress ?: 0f },
                        drawStopIndicator = {},
                        gapSize = 0.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                    )
                }
            }
        },
        bottomBar = {
            if (speech != null && speechPlayback != null) {
                ListenBar(
                    state = speech,
                    rate = readerSettings.speechRate,
                    onRateChange = { onReaderSettingsChange(readerSettings.copy(speechRate = it)) },
                    onVoiceChange = { onReaderSettingsChange(readerSettings.copy(speechVoice = it)) },
                    onPlayPause = {
                        if (speech.isPlaying) speechPlayback.pause() else speechPlayback.play()
                    },
                    onPrevious = speechPlayback::previous,
                    onNext = speechPlayback::next,
                    onClose = speechPlayback::close,
                    onHintDone = onReadFromHintDone
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection)
    ) { innerPadding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize(),
            contentPadding = PaddingValues(
                start = layout.margin,
                end = layout.margin,
                top = 16.dp,
                bottom = lookupBottomPadding(lookup)
            )
        ) {
            item(key = "header", contentType = "header") {
                ArticleHeader(
                    articleWithFeed = articleWithFeed,
                    selection = lookup.selection,
                    onWordClick = lookup.onWordClick,
                    fontFamily = layout.fontFamily
                )
            }
            contentBlocks(
                contentBlocks, lookup, layout,
                spoken = { index ->
                    speech?.current?.takeIf { it.blockIndex == index }
                        ?.let { SpokenRanges(it.range, speech.currentWord) }
                },
                onReadFrom = speechPlayback?.let { playback ->
                    { block, offset ->
                        openSpeech(playback, fromBlock = block)
                        playback.playFrom(block, offset)
                        onReadFromHintDone?.invoke()
                    }
                }
            )
            if (contentBlocks.isEmpty()) {
                item(key = "missing-content") {
                    MissingContent(
                        downloadFailure = downloadFailure,
                        isRetrying = isRefreshing,
                        onRetryClick = onRetryDownloadClick,
                        onOpenInBrowserClick = {
                            article.sourceUrl?.let { openInBrowser(context, it) }
                        },
                        modifier = Modifier.padding(vertical = 24.dp)
                    )
                }
            }
            item(key = "bottom-spacer") { Spacer(modifier = Modifier.height(32.dp)) }
        }

        // Drawn over the top of the article while a reload runs
        if (isRefreshing) {
            LinearProgressIndicator(
                modifier = Modifier
                    .padding(innerPadding)
                    .fillMaxWidth()
            )
        }

        LookupSheet(
            lookup = lookup,
            lookupResult = lookupResult,
            isLookingUp = isLookingUp,
            onClearLookup = onClearLookup,
            onReportLookup = onReportLookup
        )

        if (showSourceInfo && source != null) {
            SourceInfoSheet(source = source, onDismiss = { showSourceInfo = false })
        }

        if (showTextSheet) {
            ReaderTextSheet(
                settings = readerSettings,
                onSettingsChange = onReaderSettingsChange,
                currentTheme = currentTheme,
                onThemeChange = onThemeChange,
                onMoreSettingsClick = {
                    showTextSheet = false
                    onMoreTextSettingsClick()
                },
                onDismiss = { showTextSheet = false }
            )
        }
    }
}

@OptIn(ExperimentalTime::class)
@Preview(showBackground = true)
@Composable
fun ReaderScreenPreview() {
    HyangsangTheme {
        ReaderContent(
            articleWithFeed = ArticleWithFeed(
                article = Article(
                    id = 1,
                    feedId = 1,
                    title = "스타크래프트 2: 자유의 날개 다시 보기",
                    description = "실시간 전략 게임의 전설, 스타크래프트 2의 캠페인과 멀티플레이어 매력을 심층 분석합니다.",
                    content = listOf(
                        ContentBlock.Text(
                            "스타크래프트 II의 이야기는 오리지널 스타크래프트 출시작의 이야기를 이어가며, 스타크래프트의 종족과 스타크래프트 시리즈의 등장인물 목록을 다룬다."
                        ),
                        ContentBlock.Text(
                            "자유의 날개는 스타크래프트: 브루드 워 사건으로부터 4년 후를 배경으로 하며, 짐 레이너의 반란군과 황제 아크튜러스 멩스크가 이끄는 테란 자치령 간의 갈등에 초점을 맞춘다. 저그는 자주 위협으로 다시 나타나지만, 레이너는 결국 저그 모행성에서 무력화된 그들의 여왕 사라 케리건을 회수한다."
                        )
                    ),
                    pubDate = Clock.System.now().toString(),
                    sourceUrl = "https://www.source.url/article"
                ),
                feed = RssFeed(
                    id = 1,
                    title = "게임 소식",
                    url = "https://example.com/rss",
                    category = "게임"
                )
            ),
            onBackClick = {},
            lookupResult = emptyMap(),
            isLookingUp = false,
            onLookupWord = { _, _ -> },
            onClearLookup = {},
            readerSettings = ReaderSettings(),
            onReaderSettingsChange = {},
            currentTheme = "System default",
            onThemeChange = {},
            onSaveToggle = {},
            onMoreTextSettingsClick = {},
            isRefreshing = false,
            refreshResult = null,
            onRefreshClick = {},
            onRefreshResultShown = {},
            downloadFailure = null,
            onRetryDownloadClick = {},
            onPositionChange = { _, _ -> },
            onEndOfArticle = {}
        )
    }
}

// Shown instead of the article body when there is none: either the download failed, or the
// page had no text the parser could find, such as a photo or video page
@Composable
private fun MissingContent(
    downloadFailure: DownloadFailure?,
    isRetrying: Boolean,
    onRetryClick: () -> Unit,
    onOpenInBrowserClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = stringResource(
                when (downloadFailure) {
                    DownloadFailure.BLOCKED -> R.string.article_download_blocked
                    DownloadFailure.NOT_FOUND -> R.string.article_not_found
                    DownloadFailure.OTHER -> R.string.article_download_failed
                    null -> R.string.article_no_text
                }
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // Trying again only helps when the failure may pass
            if (downloadFailure == DownloadFailure.OTHER) {
                Button(onClick = onRetryClick, enabled = !isRetrying) {
                    Text(stringResource(R.string.try_again_button))
                }
            }
            OutlinedButton(onClick = onOpenInBrowserClick) {
                Text(stringResource(R.string.open_in_browser_button))
            }
        }
    }
}
