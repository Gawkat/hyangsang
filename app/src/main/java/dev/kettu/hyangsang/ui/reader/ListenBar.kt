package dev.kettu.hyangsang.ui.reader

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.kettu.hyangsang.R

/** Controls for reading the text aloud, shown under it while listening. */
@Composable
fun ListenBar(
    speech: ArticleSpeech,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .navigationBarsPadding()
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            when (speech.status) {
                ArticleSpeech.Status.UNAVAILABLE -> {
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
                    Box(modifier = Modifier.weight(1f))
                    IconButton(onClick = speech::previous) {
                        Icon(
                            Icons.Filled.SkipPrevious,
                            contentDescription = stringResource(R.string.listen_previous_sentence)
                        )
                    }
                    FilledIconButton(
                        onClick = { if (speech.isPlaying) speech.pause() else speech.play() },
                        enabled = speech.status == ArticleSpeech.Status.READY
                    ) {
                        if (speech.status == ArticleSpeech.Status.LOADING) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(20.dp)
                            )
                        } else {
                            Icon(
                                if (speech.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = stringResource(
                                    if (speech.isPlaying) R.string.listen_pause else R.string.listen_play
                                )
                            )
                        }
                    }
                    IconButton(onClick = speech::next) {
                        Icon(
                            Icons.Filled.SkipNext,
                            contentDescription = stringResource(R.string.listen_next_sentence)
                        )
                    }
                    Box(modifier = Modifier.weight(1f))
                }
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.listen_stop))
            }
        }
    }
}

// The system's text-to-speech settings, where voices are downloaded
private const val TTS_SETTINGS_ACTION = "com.android.settings.TTS_SETTINGS"
