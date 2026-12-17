package dev.kettu.hyangsang.ui.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.Dataset
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.HighQuality
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Numbers
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import dev.kettu.hyangsang.BuildConfig
import dev.kettu.hyangsang.Constants
import dev.kettu.hyangsang.R
import dev.kettu.hyangsang.ui.components.ManageFeedsIcon
import dev.kettu.hyangsang.data.local.entity.RssFeed
import dev.kettu.hyangsang.data.prefs.ArticleRetention
import dev.kettu.hyangsang.data.prefs.ContentRetention
import dev.kettu.hyangsang.data.prefs.FeedSyncInterval
import dev.kettu.hyangsang.data.prefs.ReaderFont
import dev.kettu.hyangsang.data.prefs.ReaderSettings
import dev.kettu.hyangsang.data.prefs.ReadingSpeed
import dev.kettu.hyangsang.data.prefs.SpeechEngineChoice
import dev.kettu.hyangsang.data.prefs.SpeechQuality
import dev.kettu.hyangsang.playback.supertonic.SupertonicVoice
import dev.kettu.hyangsang.playback.supertonic.VoicePreview
import dev.kettu.hyangsang.playback.supertonic.SupertonicDataState
import dev.kettu.hyangsang.playback.supertonic.SupertonicDownload
import dev.kettu.hyangsang.ui.reader.formatLineSpacing
import dev.kettu.hyangsang.ui.theme.HyangsangTheme
import dev.kettu.hyangsang.ui.theme.ThemePalette
import dev.kettu.hyangsang.ui.utils.DateTimeUtils

private enum class SettingsDialog {
    THEME, PALETTE, READING_SPEED, SPEECH_ENGINE, SPEECH_VOICE, SPEECH_QUALITY, SUPERTONIC_DOWNLOAD, SUPERTONIC_DATA, FEED_SYNC_INTERVAL, ARTICLE_RETENTION, CONTENT_RETENTION, DICTIONARY_ATTRIBUTION, LANGUAGE_DATA_ATTRIBUTION, PALETTE_ATTRIBUTION, DELETE_LOOKUP_REPORTS
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    currentTheme: String,
    onThemeChange: (String) -> Unit,
    currentPalette: ThemePalette,
    onPaletteChange: (ThemePalette) -> Unit,
    readerSettings: ReaderSettings,
    onTextLayoutClick: () -> Unit,
    readingSpeed: ReadingSpeed,
    onReadingSpeedChange: (ReadingSpeed) -> Unit,
    supertonicSupported: Boolean,
    speechEngine: SpeechEngineChoice,
    onSpeechEngineChange: (SpeechEngineChoice) -> Unit,
    supertonicData: SupertonicDataState,
    onDownloadSupertonic: () -> Unit,
    onCancelSupertonicDownload: () -> Unit,
    onDeleteSupertonic: () -> Unit,
    onSpeechVoiceChange: (String) -> Unit,
    speechQuality: SpeechQuality,
    onSpeechQualityChange: (SpeechQuality) -> Unit,
    // Before a voice's sample is read, such as to pause what's being read aloud
    onPreviewVoice: () -> Unit,
    showUnreadCounts: Boolean,
    onShowUnreadCountsChange: (Boolean) -> Unit,
    feedSyncInterval: FeedSyncInterval,
    onFeedSyncIntervalChange: (FeedSyncInterval) -> Unit,
    articleRetention: ArticleRetention,
    onArticleRetentionChange: (ArticleRetention) -> Unit,
    contentRetention: ContentRetention,
    onContentRetentionChange: (ContentRetention) -> Unit,
    collectLookupReports: Boolean,
    onCollectLookupReportsChange: (Boolean) -> Unit,
    lookupReportCount: Int,
    onShareLookupReports: () -> Unit,
    onDeleteLookupReports: () -> Unit,
    feeds: List<RssFeed>,
    hasNewDefaultFeeds: Boolean,
    onManageFeedsClick: () -> Unit,
    onOssLicensesClick: () -> Unit,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var openDialog by rememberSaveable { mutableStateOf<SettingsDialog?>(null) }
    val voicePreview = remember { VoicePreview(context.applicationContext) }
    DisposableEffect(voicePreview) { onDispose { voicePreview.close() } }
    val supertonicVoice = readerSettings.speechVoice?.let { SupertonicVoice.of(it) } ?: SupertonicVoice.entries.first()

    val themeOptions = listOf(
        "Light" to stringResource(R.string.theme_light),
        "Dark" to stringResource(R.string.theme_dark),
        "System default" to stringResource(R.string.theme_system)
    )
    val paletteOptions = buildList {
        add(ThemePalette.HYANGSANG to stringResource(R.string.palette_hyangsang))
        add(ThemePalette.SOLARIZED to stringResource(R.string.palette_solarized))
        add(ThemePalette.GRUVBOX to stringResource(R.string.palette_gruvbox))
        if (ThemePalette.isDynamicAvailable) {
            add(ThemePalette.DYNAMIC to stringResource(R.string.palette_dynamic))
        }
    }

    val readingSpeedOptions = listOf(
        ReadingSpeed.BEGINNER to R.string.reading_speed_beginner,
        ReadingSpeed.INTERMEDIATE to R.string.reading_speed_intermediate,
        ReadingSpeed.ADVANCED to R.string.reading_speed_advanced,
        ReadingSpeed.FLUENT to R.string.reading_speed_fluent
    ).map { (speed, label) ->
        speed to pluralStringResource(
            R.plurals.reading_speed_option, speed.wordsPerMinute, stringResource(label), speed.wordsPerMinute
        )
    }
    val feedSyncOptions = listOf(
        FeedSyncInterval.OFF to stringResource(R.string.background_refresh_off),
        FeedSyncInterval.SIX_HOURS to stringResource(R.string.background_refresh_6_hours),
        FeedSyncInterval.TWELVE_HOURS to stringResource(R.string.background_refresh_12_hours),
        FeedSyncInterval.DAILY to stringResource(R.string.background_refresh_daily)
    )
    val articleRetentionOptions = listOf(
        ArticleRetention.ONE_MONTH to stringResource(R.string.retention_one_month),
        ArticleRetention.THREE_MONTHS to stringResource(R.string.retention_three_months),
        ArticleRetention.ONE_YEAR to stringResource(R.string.retention_one_year),
        ArticleRetention.FOREVER to stringResource(R.string.retention_forever)
    )
    val contentRetentionOptions = listOf(
        ContentRetention.ONE_WEEK to stringResource(R.string.retention_one_week),
        ContentRetention.TWO_WEEKS to stringResource(R.string.retention_two_weeks),
        ContentRetention.ONE_MONTH to stringResource(R.string.retention_one_month),
        ContentRetention.FOREVER to stringResource(R.string.retention_forever)
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back_button)
                        )
                    }
                }
            )
        },
        contentWindowInsets = WindowInsets.safeDrawing,
        modifier = modifier
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            SectionHeader(stringResource(R.string.appearance_section))
            SettingsItem(
                icon = Icons.Outlined.Contrast,
                title = stringResource(R.string.theme_setting),
                summary = themeOptions.labelFor(currentTheme),
                onClick = { openDialog = SettingsDialog.THEME }
            )
            SettingsItem(
                icon = Icons.Outlined.Palette,
                title = stringResource(R.string.palette_setting),
                summary = paletteOptions.labelFor(currentPalette),
                onClick = { openDialog = SettingsDialog.PALETTE }
            )

            SectionHeader(stringResource(R.string.reader_preferences_section))
            ListItem(
                supportingContent = {
                    Text(
                        stringResource(
                            R.string.text_layout_summary,
                            readerSettings.textSize,
                            stringResource(
                                if (readerSettings.font == ReaderFont.SERIF) R.string.font_serif else R.string.font_sans
                            ),
                            formatLineSpacing(readerSettings.lineSpacing)
                        )
                    )
                },
                leadingContent = { Icon(Icons.Outlined.FormatSize, contentDescription = null) },
                trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
                modifier = Modifier.clickable(onClick = onTextLayoutClick)
            ) { Text(stringResource(R.string.text_layout_title)) }
            SettingsItem(
                icon = Icons.Outlined.Speed,
                title = stringResource(R.string.reading_speed_setting),
                summary = readingSpeedOptions.labelFor(readingSpeed),
                onClick = { openDialog = SettingsDialog.READING_SPEED }
            )

            // Supertonic is the only other engine, so without it there's nothing to choose
            if (supertonicSupported) {
                SectionHeader(stringResource(R.string.reading_aloud_section))
                SettingsItem(
                    icon = Icons.Outlined.RecordVoiceOver,
                    title = stringResource(R.string.speech_engine_setting),
                    summary = stringResource(
                        if (speechEngine == SpeechEngineChoice.SUPERTONIC) {
                            R.string.speech_engine_supertonic
                        } else {
                            R.string.speech_engine_system
                        }
                    ),
                    onClick = { openDialog = SettingsDialog.SPEECH_ENGINE }
                )
                if (speechEngine == SpeechEngineChoice.SUPERTONIC && supertonicData is SupertonicDataState.Installed) {
                    SettingsItem(
                        icon = Icons.Outlined.Person,
                        title = stringResource(R.string.speech_voice_setting),
                        summary = stringResource(supertonicVoice.nameRes) + " · " +
                            stringResource(supertonicVoice.description),
                        onClick = { openDialog = SettingsDialog.SPEECH_VOICE }
                    )
                    SettingsItem(
                        icon = Icons.Outlined.HighQuality,
                        title = stringResource(R.string.speech_quality_setting),
                        summary = stringResource(
                            if (speechQuality == SpeechQuality.HIGH) R.string.speech_quality_high else R.string.speech_quality_standard
                        ),
                        onClick = { openDialog = SettingsDialog.SPEECH_QUALITY }
                    )
                }
                SupertonicDataItem(
                    state = supertonicData,
                    onRetry = { openDialog = SettingsDialog.SUPERTONIC_DOWNLOAD },
                    onCancel = onCancelSupertonicDownload,
                    onOpen = { openDialog = SettingsDialog.SUPERTONIC_DATA }
                )
            }

            SectionHeader(stringResource(R.string.feeds_title))
            ListItem(
                supportingContent = { FeedsSummary(feeds) },
                leadingContent = { ManageFeedsIcon(hasNewFeeds = hasNewDefaultFeeds) },
                trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
                modifier = Modifier.clickable(onClick = onManageFeedsClick)
            ) { Text(stringResource(R.string.manage_feeds)) }
            SettingsItem(
                icon = Icons.Outlined.Sync,
                title = stringResource(R.string.background_refresh_setting),
                summary = feedSyncOptions.labelFor(feedSyncInterval),
                onClick = { openDialog = SettingsDialog.FEED_SYNC_INTERVAL }
            )
            ListItem(
                supportingContent = { Text(stringResource(R.string.unread_counts_summary)) },
                leadingContent = { Icon(Icons.Outlined.Numbers, contentDescription = null) },
                trailingContent = { Switch(checked = showUnreadCounts, onCheckedChange = null) },
                modifier = Modifier.toggleable(
                    value = showUnreadCounts,
                    onValueChange = onShowUnreadCountsChange,
                    role = Role.Switch
                )
            ) { Text(stringResource(R.string.unread_counts_setting)) }

            SectionHeader(stringResource(R.string.dictionary_section))
            ListItem(
                supportingContent = { Text(stringResource(R.string.collect_lookup_reports_summary)) },
                leadingContent = { Icon(Icons.Outlined.Flag, contentDescription = null) },
                trailingContent = { Switch(checked = collectLookupReports, onCheckedChange = null) },
                modifier = Modifier.toggleable(
                    value = collectLookupReports,
                    onValueChange = onCollectLookupReportsChange,
                    role = Role.Switch
                )
            ) { Text(stringResource(R.string.collect_lookup_reports_setting)) }
            // Reports saved before turning the setting off can still be shared
            if (lookupReportCount > 0) {
                SettingsItem(
                    icon = Icons.Outlined.Share,
                    title = stringResource(R.string.share_lookup_reports),
                    summary = pluralStringResource(R.plurals.lookup_reports_saved, lookupReportCount, lookupReportCount),
                    onClick = onShareLookupReports
                )
                SettingsItem(
                    icon = Icons.Outlined.Delete,
                    title = stringResource(R.string.delete_lookup_reports),
                    onClick = { openDialog = SettingsDialog.DELETE_LOOKUP_REPORTS }
                )
            }

            SectionHeader(stringResource(R.string.storage_section))
            SettingsItem(
                icon = Icons.Outlined.History,
                title = stringResource(R.string.article_retention_setting),
                summary = if (articleRetention == ArticleRetention.FOREVER) {
                    stringResource(R.string.article_retention_summary_forever)
                } else {
                    stringResource(
                        R.string.article_retention_summary,
                        articleRetentionOptions.labelFor(articleRetention)
                    )
                },
                onClick = { openDialog = SettingsDialog.ARTICLE_RETENTION }
            )
            SettingsItem(
                icon = Icons.Outlined.Storage,
                title = stringResource(R.string.content_retention_setting),
                summary = if (contentRetention == ContentRetention.FOREVER) {
                    stringResource(R.string.content_retention_summary_forever)
                } else {
                    stringResource(
                        R.string.content_retention_summary,
                        contentRetentionOptions.labelFor(contentRetention)
                    )
                },
                onClick = { openDialog = SettingsDialog.CONTENT_RETENTION }
            )

            SectionHeader(stringResource(R.string.about_label))
            SettingsItem(
                icon = Icons.AutoMirrored.Outlined.Article,
                title = stringResource(R.string.oss_licenses_nav),
                onClick = onOssLicensesClick
            )
            SettingsItem(
                icon = Icons.AutoMirrored.Outlined.MenuBook,
                title = stringResource(R.string.dictionary_attribution_label),
                onClick = { openDialog = SettingsDialog.DICTIONARY_ATTRIBUTION }
            )
            SettingsItem(
                icon = Icons.Outlined.Dataset,
                title = stringResource(R.string.language_data_attribution_label),
                onClick = { openDialog = SettingsDialog.LANGUAGE_DATA_ATTRIBUTION }
            )
            SettingsItem(
                icon = Icons.Outlined.Palette,
                title = stringResource(R.string.palette_attribution_label),
                onClick = { openDialog = SettingsDialog.PALETTE_ATTRIBUTION }
            )
            ListItem(
                supportingContent = { Text(stringResource(R.string.report_issue_summary)) },
                leadingContent = { Icon(Icons.Outlined.BugReport, contentDescription = null) },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null)
                },
                modifier = Modifier.clickable {
                    openInBrowser(context, Constants.GITHUB_REPORT_ISSUE_URL)
                }
            ) { Text(stringResource(R.string.report_issue_nav)) }
            ListItem(
                supportingContent = {
                    Text(
                        stringResource(
                            R.string.released_label,
                            DateTimeUtils.formatMonthYear(BuildConfig.BUILD_TIME)
                        )
                    )
                },
                leadingContent = { Icon(Icons.Outlined.Info, contentDescription = null) }
            ) {
                Text(stringResource(R.string.version_label, BuildConfig.VERSION_NAME))
            }
        }
    }

    val dismiss = { openDialog = null }
    when (openDialog) {
        SettingsDialog.THEME -> ChoiceDialog(
            title = stringResource(R.string.theme_setting),
            options = themeOptions,
            selected = currentTheme,
            onSelect = { onThemeChange(it); dismiss() },
            onDismiss = dismiss
        )

        SettingsDialog.PALETTE -> ChoiceDialog(
            title = stringResource(R.string.palette_setting),
            options = paletteOptions,
            selected = currentPalette,
            onSelect = { onPaletteChange(it); dismiss() },
            onDismiss = dismiss
        )

        SettingsDialog.READING_SPEED -> ChoiceDialog(
            title = stringResource(R.string.reading_speed_setting),
            options = readingSpeedOptions,
            selected = readingSpeed,
            onSelect = { onReadingSpeedChange(it); dismiss() },
            onDismiss = dismiss
        )

        SettingsDialog.SPEECH_ENGINE -> DescribedChoiceDialog(
            title = stringResource(R.string.speech_engine_setting),
            options = listOf(
                Triple(
                    SpeechEngineChoice.SYSTEM,
                    stringResource(R.string.speech_engine_system),
                    stringResource(R.string.speech_engine_system_description)
                ),
                Triple(
                    SpeechEngineChoice.SUPERTONIC,
                    stringResource(R.string.speech_engine_supertonic),
                    stringResource(
                        R.string.speech_engine_supertonic_description,
                        Formatter.formatShortFileSize(context, SupertonicDownload.SIZE_BYTES)
                    )
                )
            ),
            selected = speechEngine,
            onSelect = { engine ->
                when {
                    engine == SpeechEngineChoice.SYSTEM || supertonicData is SupertonicDataState.Installed -> {
                        onSpeechEngineChange(engine)
                        dismiss()
                    }
                    // Supertonic becomes the engine once it's downloaded
                    supertonicData is SupertonicDataState.Downloading -> dismiss()
                    else -> openDialog = SettingsDialog.SUPERTONIC_DOWNLOAD
                }
            },
            onDismiss = dismiss
        )

        SettingsDialog.SPEECH_QUALITY -> DescribedChoiceDialog(
            title = stringResource(R.string.speech_quality_setting),
            options = listOf(
                Triple(
                    SpeechQuality.STANDARD,
                    stringResource(R.string.speech_quality_standard),
                    stringResource(R.string.speech_quality_standard_description)
                ),
                Triple(
                    SpeechQuality.HIGH,
                    stringResource(R.string.speech_quality_high),
                    stringResource(R.string.speech_quality_high_description)
                )
            ),
            selected = speechQuality,
            onSelect = { onSpeechQualityChange(it); dismiss() },
            onDismiss = dismiss
        )

        SettingsDialog.SPEECH_VOICE -> {
            val previewing by voicePreview.playing.collectAsState()
            DescribedChoiceDialog(
                title = stringResource(R.string.speech_voice_setting),
                options = SupertonicVoice.entries.map {
                    Triple(it, stringResource(it.nameRes), stringResource(it.description))
                },
                selected = supertonicVoice,
                onSelect = { onSpeechVoiceChange(it.id) },
                onDismiss = { voicePreview.stop(); dismiss() },
                dismissLabel = stringResource(R.string.close),
                trailing = { voice ->
                    val playing = previewing == voice.id
                    IconButton(onClick = {
                        if (playing) {
                            voicePreview.stop()
                        } else {
                            onPreviewVoice()
                            voicePreview.play(voice.id, readerSettings.speechRate, speechQuality)
                        }
                    }) {
                        Icon(
                            if (playing) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                            contentDescription = stringResource(
                                if (playing) R.string.speech_voice_stop_sample else R.string.speech_voice_play_sample,
                                stringResource(voice.nameRes)
                            )
                        )
                    }
                }
            )
        }

        SettingsDialog.SUPERTONIC_DOWNLOAD -> SupertonicDownloadDialog(
            onDownload = { onDownloadSupertonic(); dismiss() },
            onDismiss = dismiss
        )

        SettingsDialog.SUPERTONIC_DATA -> {
            val bytes = (supertonicData as? SupertonicDataState.Installed)?.bytes
            if (bytes == null) {
                dismiss()
            } else {
                AlertDialog(
                    onDismissRequest = dismiss,
                    title = { Text(stringResource(R.string.supertonic_voice_data)) },
                    text = {
                        HtmlText(
                            stringResource(
                                R.string.supertonic_voice_data_text,
                                Formatter.formatShortFileSize(context, bytes),
                                SupertonicDownload.LICENSE_URL
                            )
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = { onDeleteSupertonic(); dismiss() }) {
                            Text(stringResource(R.string.delete))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = dismiss) { Text(stringResource(R.string.close)) }
                    }
                )
            }
        }

        SettingsDialog.FEED_SYNC_INTERVAL -> ChoiceDialog(
            title = stringResource(R.string.background_refresh_setting),
            options = feedSyncOptions,
            selected = feedSyncInterval,
            onSelect = { onFeedSyncIntervalChange(it); dismiss() },
            onDismiss = dismiss
        )

        SettingsDialog.ARTICLE_RETENTION -> ChoiceDialog(
            title = stringResource(R.string.article_retention_setting),
            options = articleRetentionOptions,
            selected = articleRetention,
            onSelect = { onArticleRetentionChange(it); dismiss() },
            onDismiss = dismiss
        )

        SettingsDialog.CONTENT_RETENTION -> ChoiceDialog(
            title = stringResource(R.string.content_retention_setting),
            options = contentRetentionOptions,
            selected = contentRetention,
            onSelect = { onContentRetentionChange(it); dismiss() },
            onDismiss = dismiss
        )

        SettingsDialog.DELETE_LOOKUP_REPORTS -> AlertDialog(
            onDismissRequest = dismiss,
            title = {
                Text(pluralStringResource(R.plurals.delete_lookup_reports_title, lookupReportCount, lookupReportCount))
            },
            confirmButton = {
                TextButton(onClick = { onDeleteLookupReports(); dismiss() }) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = {
                TextButton(onClick = dismiss) { Text(stringResource(android.R.string.cancel)) }
            }
        )

        SettingsDialog.DICTIONARY_ATTRIBUTION -> AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(stringResource(R.string.dictionary_attribution_label)) },
            text = { Text(stringResource(R.string.dictionary_attribution_text)) },
            confirmButton = {
                TextButton(onClick = {
                    openInBrowser(context, Constants.DICTIONARY_COPYRIGHT_URL)
                }) {
                    Text(stringResource(R.string.view_license_information))
                }
            },
            dismissButton = {
                TextButton(onClick = dismiss) {
                    Text(stringResource(android.R.string.ok))
                }
            }
        )

        SettingsDialog.LANGUAGE_DATA_ATTRIBUTION -> HtmlAttributionDialog(
            title = stringResource(R.string.language_data_attribution_label),
            html = stringResource(R.string.language_data_attribution_text),
            onDismiss = dismiss
        )

        SettingsDialog.PALETTE_ATTRIBUTION -> HtmlAttributionDialog(
            title = stringResource(R.string.palette_attribution_label),
            html = stringResource(R.string.palette_attribution_text),
            onDismiss = dismiss
        )

        null -> Unit
    }
}

fun openInBrowser(context: Context, url: String) {
    context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
}

private fun <T> List<Pair<T, String>>.labelFor(value: T): String =
    firstOrNull { it.first == value }?.second ?: ""

// Text with links, scrollable as it can be long
@Composable
private fun HtmlText(html: String) {
    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        Text(
            AnnotatedString.fromHtml(
                html,
                linkStyles = TextLinkStyles(
                    style = SpanStyle(
                        color = MaterialTheme.colorScheme.primary,
                        textDecoration = TextDecoration.Underline
                    )
                )
            )
        )
    }
}

// An attribution with links
@Composable
private fun HtmlAttributionDialog(title: String, html: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { HtmlText(html) },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(android.R.string.ok))
            }
        }
    )
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 4.dp)
    )
}

@Composable
private fun SettingsItem(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    summary: String? = null
) {
    ListItem(
        supportingContent = summary?.let { { Text(it) } },
        leadingContent = { Icon(icon, contentDescription = null) },
        modifier = Modifier.clickable(onClick = onClick)
    ) { Text(title) }
}

// "7 of 8 on · 1 couldn't update", with the failure part in the error colour
@Composable
private fun FeedsSummary(feeds: List<RssFeed>) {
    val enabled = feeds.count { it.isEnabled }
    val failed = feeds.count { it.isEnabled && it.lastSyncError != null }
    val enabledText = stringResource(R.string.feeds_enabled_summary, enabled, feeds.size)
    val failedText = pluralStringResource(R.plurals.feeds_failed_summary, failed, failed)
    val errorColor = MaterialTheme.colorScheme.error

    Text(
        buildAnnotatedString {
            append(enabledText)
            if (failed > 0) {
                append(" · ")
                withStyle(SpanStyle(color = errorColor)) { append(failedText) }
            }
        }
    )
}

// The download in progress, the voice data once it's there, or a failed download to try again
@Composable
private fun SupertonicDataItem(
    state: SupertonicDataState,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onOpen: () -> Unit
) {
    val context = LocalContext.current
    when (state) {
        is SupertonicDataState.Downloading -> ListItem(
            supportingContent = {
                Column {
                    Text(
                        when {
                            state.waiting -> stringResource(R.string.supertonic_download_waiting)
                            state.total != null -> stringResource(
                                R.string.supertonic_download_progress,
                                Formatter.formatShortFileSize(context, state.done),
                                Formatter.formatShortFileSize(context, state.total)
                            )
                            else -> Formatter.formatShortFileSize(context, state.done)
                        }
                    )
                    val total = state.total
                    if (total != null && !state.waiting) {
                        LinearProgressIndicator(
                            progress = { state.done.toFloat() / total },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp)
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp)
                        )
                    }
                }
            },
            leadingContent = { Icon(Icons.Outlined.Download, contentDescription = null) },
            trailingContent = {
                IconButton(onClick = onCancel) {
                    Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.supertonic_download_cancel))
                }
            }
        ) { Text(stringResource(R.string.supertonic_downloading)) }

        SupertonicDataState.Failed -> SettingsItem(
            icon = Icons.Outlined.ErrorOutline,
            title = stringResource(R.string.supertonic_download_failed),
            summary = stringResource(R.string.supertonic_download_retry),
            onClick = onRetry
        )

        is SupertonicDataState.Installed -> SettingsItem(
            icon = Icons.Outlined.Storage,
            title = stringResource(R.string.supertonic_voice_data),
            summary = Formatter.formatShortFileSize(context, state.bytes),
            onClick = onOpen
        )

        SupertonicDataState.NotInstalled -> Unit
    }
}

// A choice of options that each have a description under them, and optionally a button beside them
@Composable
private fun <T> DescribedChoiceDialog(
    title: String,
    options: List<Triple<T, String, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
    dismissLabel: String = stringResource(android.R.string.cancel),
    trailing: (@Composable (T) -> Unit)? = null
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                Modifier
                    .selectableGroup()
                    .verticalScroll(rememberScrollState())
            ) {
                options.forEach { (value, label, description) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = value == selected,
                                onClick = { onSelect(value) },
                                role = Role.RadioButton
                            )
                            .padding(vertical = 8.dp)
                    ) {
                        RadioButton(selected = value == selected, onClick = null)
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 16.dp)
                        ) {
                            Text(text = label, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = description,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        trailing?.invoke(value)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(dismissLabel) }
        }
    )
}

// Asks before downloading, saying what it costs and what the license forbids. Asks to show
// notifications too, for the download's progress, though it downloads without them
@Composable
private fun SupertonicDownloadDialog(onDownload: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { onDownload() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.supertonic_download_title)) },
        text = {
            HtmlText(
                stringResource(
                    R.string.supertonic_download_text,
                    Formatter.formatShortFileSize(context, SupertonicDownload.SIZE_BYTES),
                    SupertonicDownload.LICENSE_URL
                )
            )
        },
        confirmButton = {
            TextButton(onClick = {
                val ask = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
                if (ask) {
                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    onDownload()
                }
            }) {
                Text(stringResource(R.string.supertonic_download))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        }
    )
}

@Composable
private fun <T> ChoiceDialog(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.selectableGroup()) {
                options.forEach { (value, label) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .selectable(
                                selected = value == selected,
                                onClick = { onSelect(value) },
                                role = Role.RadioButton
                            )
                    ) {
                        RadioButton(selected = value == selected, onClick = null)
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(start = 16.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        }
    )
}

@Preview(showBackground = true)
@Composable
fun SettingsScreenPreview() {
    HyangsangTheme {
        SettingsScreen(
            currentTheme = "System default",
            onThemeChange = {},
            currentPalette = ThemePalette.HYANGSANG,
            onPaletteChange = {},
            readerSettings = ReaderSettings(),
            onTextLayoutClick = {},
            readingSpeed = ReadingSpeed.DEFAULT,
            onReadingSpeedChange = {},
            supertonicSupported = true,
            speechEngine = SpeechEngineChoice.SUPERTONIC,
            onSpeechEngineChange = {},
            supertonicData = SupertonicDataState.Installed(147_000_000L),
            onDownloadSupertonic = {},
            onCancelSupertonicDownload = {},
            onDeleteSupertonic = {},
            onSpeechVoiceChange = {},
            speechQuality = SpeechQuality.STANDARD,
            onSpeechQualityChange = {},
            onPreviewVoice = {},
            showUnreadCounts = false,
            onShowUnreadCountsChange = {},
            feedSyncInterval = FeedSyncInterval.DEFAULT,
            onFeedSyncIntervalChange = {},
            articleRetention = ArticleRetention.DEFAULT,
            onArticleRetentionChange = {},
            contentRetention = ContentRetention.DEFAULT,
            onContentRetentionChange = {},
            collectLookupReports = true,
            onCollectLookupReportsChange = {},
            lookupReportCount = 3,
            onShareLookupReports = {},
            onDeleteLookupReports = {},
            feeds = emptyList(),
            hasNewDefaultFeeds = false,
            onManageFeedsClick = {},
            onOssLicensesClick = {},
            onBackClick = {}
        )
    }
}
