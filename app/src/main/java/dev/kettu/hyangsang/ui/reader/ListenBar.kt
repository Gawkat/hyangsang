package dev.kettu.hyangsang.ui.reader

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.kettu.hyangsang.R
import dev.kettu.hyangsang.data.prefs.ReaderSettings
import dev.kettu.hyangsang.playback.SpeechPlayback
import dev.kettu.hyangsang.playback.SpeechState
import dev.kettu.hyangsang.playback.supertonic.SupertonicVoice

/**
 * Controls for reading the text aloud, shown under it while listening. While [onHintDone] isn't
 * null, a hint above them says a sentence can be long-pressed to read from it.
 */
@Composable
fun ListenBar(
    state: SpeechState,
    rate: Float,
    onRateChange: (Float) -> Unit,
    onVoiceChange: (String) -> Unit,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onHintDone: (() -> Unit)? = null
) {
    val context = LocalContext.current
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.navigationBarsPadding()) {
            if (state.fellBack && state.status != SpeechState.Status.UNAVAILABLE) {
                Text(
                    text = stringResource(R.string.listen_fell_back),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp)
                )
            }
            if (onHintDone != null && state.status != SpeechState.Status.UNAVAILABLE) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 24.dp, end = 8.dp, top = 8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.listen_read_from_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onHintDone) {
                        Text(stringResource(R.string.got_it))
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)
            ) {
                when (state.status) {
                    SpeechState.Status.UNAVAILABLE -> {
                        Text(
                            text = stringResource(R.string.listen_no_voice),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 8.dp)
                        )
                        TextButton(onClick = {
                            try {
                                context.startActivity(Intent(TTS_SETTINGS_ACTION))
                            } catch (_: ActivityNotFoundException) {
                                // Not every device has the screen
                            }
                        }) {
                            Text(stringResource(R.string.listen_voice_settings))
                        }
                    }

                    else -> {
                        Box(modifier = Modifier.width(SIDE_SLOT_WIDTH)) {
                            SpeedButton(
                                rate = rate,
                                onRateChange = onRateChange,
                                voices = state.voices,
                                voice = state.voice,
                                onVoiceChange = onVoiceChange
                            )
                        }
                        Box(modifier = Modifier.weight(1f))
                        IconButton(onClick = onPrevious) {
                            Icon(
                                Icons.Filled.SkipPrevious,
                                contentDescription = stringResource(R.string.listen_previous_sentence)
                            )
                        }
                        FilledIconButton(
                            onClick = onPlayPause,
                            enabled = state.status == SpeechState.Status.READY
                        ) {
                            if (state.status == SpeechState.Status.LOADING) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(20.dp)
                                )
                            } else {
                                Icon(
                                    if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    contentDescription = stringResource(
                                        if (state.isPlaying) R.string.listen_pause else R.string.listen_play
                                    )
                                )
                            }
                        }
                        IconButton(onClick = onNext) {
                            Icon(
                                Icons.Filled.SkipNext,
                                contentDescription = stringResource(R.string.listen_next_sentence)
                            )
                        }
                        Box(modifier = Modifier.weight(1f))
                    }
                }
                // As wide as the speed button's slot, so the playback buttons are centred
                Box(
                    contentAlignment = Alignment.CenterEnd,
                    modifier = Modifier.width(SIDE_SLOT_WIDTH)
                ) {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.listen_stop))
                    }
                }
            }
        }
    }
}

// The speed, and the voice when there's more than one to choose from
@Composable
private fun SpeedButton(
    rate: Float,
    onRateChange: (Float) -> Unit,
    voices: List<String>,
    voice: String?,
    onVoiceChange: (String) -> Unit
) {
    var showMenu by remember { mutableStateOf(false) }
    val description = stringResource(R.string.listen_speed, formatRate(rate))
    val chooseVoice = voices.size > 1
    Box {
        TextButton(
            onClick = { showMenu = true },
            modifier = Modifier.semantics { contentDescription = description }
        ) {
            Text(formatRate(rate))
        }
        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
            if (chooseVoice) MenuHeading(stringResource(R.string.listen_speed_heading))
            for (option in ReaderSettings.SPEECH_RATES) {
                DropdownMenuItem(
                    text = { Text(formatRate(option)) },
                    trailingIcon = checkIf(option == rate),
                    onClick = {
                        showMenu = false
                        onRateChange(option)
                    }
                )
            }
            if (chooseVoice) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                MenuHeading(stringResource(R.string.listen_voice_heading))
                voices.forEachIndexed { index, name ->
                    DropdownMenuItem(
                        text = { VoiceLabel(name, index) },
                        trailingIcon = checkIf(name == voice),
                        onClick = {
                            showMenu = false
                            onVoiceChange(name)
                        }
                    )
                }
            }
        }
    }
}

// Supertonic's voices by name and what they sound like. The system engine's are numbered, since
// its names for them mean nothing to a reader.
@Composable
private fun VoiceLabel(name: String, index: Int) {
    val voice = SupertonicVoice.of(name)
    if (voice == null) {
        Text(stringResource(R.string.listen_voice_number, index + 1))
        return
    }
    Column {
        Text(stringResource(voice.nameRes))
        Text(
            text = stringResource(voice.description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun MenuHeading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .semantics { heading() }
    )
}

private fun checkIf(checked: Boolean): (@Composable () -> Unit)? =
    if (checked) {
        { Icon(Icons.Filled.Check, contentDescription = null) }
    } else {
        null
    }

private val SIDE_SLOT_WIDTH = 72.dp

// As 0.8× or 1×
private fun formatRate(rate: Float): String = rate.toString().removeSuffix(".0") + "×"

// The system's text-to-speech settings, where voices are downloaded
private const val TTS_SETTINGS_ACTION = "com.android.settings.TTS_SETTINGS"

/**
 * Pauses reading aloud while a word looked up in the text is shown, and once its sheet closes,
 * reads on from the start of the sentence it stopped in. Reading paused before the lookup, or
 * closed or started again during it, is left as it is.
 */
@Composable
fun PauseForLookup(lookup: WordLookup, listening: Boolean, speechPlayback: SpeechPlayback?) {
    var pausedForLookup by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(lookup.showSheet) {
        val playback = speechPlayback ?: return@LaunchedEffect
        if (lookup.showSheet) {
            if (listening && playback.state.value.isPlaying) {
                playback.pause()
                pausedForLookup = true
            }
        } else if (pausedForLookup) {
            pausedForLookup = false
            if (listening && !playback.state.value.isPlaying) playback.play()
        }
    }
}
