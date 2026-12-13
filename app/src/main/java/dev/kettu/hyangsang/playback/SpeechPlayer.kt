package dev.kettu.hyangsang.playback

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * [SpeechPlayback] as a media player, for the media session that shows it in the notification
 * and on the lock screen. Each sentence is an item in the playlist, so skipping goes from sentence
 * to sentence. The sentence being read shows as the title, a phrase at a time when the engine
 * reports words, since a longer title scrolls slower than it's read.
 */
@OptIn(UnstableApi::class)
class SpeechPlayer(
    private val playback: SpeechPlayback,
    looper: Looper
) : SimpleBasePlayer(looper) {

    // Built once per article or chapter, since the state is read again for every sentence
    private var playlistFor: SpeechState? = null
    private var playlist: List<MediaItemData> = emptyList()

    // The playlist with the current item's title cut to the phrase being read
    private var titledFrom: List<MediaItemData>? = null
    private var titledIndex = -1
    private var titledTitle = ""
    private var titledPlaylist: List<MediaItemData> = emptyList()

    /** Reads the playback's state again, after it changed. */
    fun refresh() = invalidateState()

    override fun getState(): State {
        val speech = playback.state.value
        val builder = State.Builder().setAvailableCommands(COMMANDS)
        if (speech.source == null || speech.sentences.isEmpty()) {
            return builder.setPlaybackState(Player.STATE_IDLE).build()
        }

        val ended = speech.currentIndex !in speech.sentences.indices
        return builder
            .setPlaylist(titledPlaylistOf(speech))
            .setCurrentMediaItemIndex(if (ended) speech.sentences.lastIndex else speech.currentIndex)
            .setContentPositionMs(0)
            .setPlayWhenReady(speech.isPlaying, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(
                when {
                    speech.status == SpeechState.Status.UNAVAILABLE -> Player.STATE_IDLE
                    speech.status == SpeechState.Status.LOADING -> Player.STATE_BUFFERING
                    ended -> Player.STATE_ENDED
                    else -> Player.STATE_READY
                }
            )
            .build()
    }

    private fun titledPlaylistOf(speech: SpeechState): List<MediaItemData> {
        val playlist = playlistOf(speech)
        val index = speech.currentIndex
        val title = spokenTitle(speech)
        if (title == null || title == speech.sentences[index].text) return playlist

        if (titledFrom !== playlist || titledIndex != index || titledTitle != title) {
            titledPlaylist = playlist.toMutableList().also { it[index] = itemData(speech, index, title) }
            titledFrom = playlist
            titledIndex = index
            titledTitle = title
        }
        return titledPlaylist
    }

    private fun playlistOf(speech: SpeechState): List<MediaItemData> {
        val cached = playlistFor
        if (cached != null && cached.source == speech.source && cached.sentences === speech.sentences) {
            return playlist
        }
        playlist = speech.sentences.mapIndexed { index, sentence -> itemData(speech, index, sentence.text) }
        playlistFor = speech
        return playlist
    }

    private fun itemData(speech: SpeechState, index: Int, title: String): MediaItemData {
        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(speech.title)
            .setAlbumTitle(speech.subtitle)
            .setMediaType(
                when (speech.source) {
                    is SpeechSource.BookChapter -> MediaMetadata.MEDIA_TYPE_AUDIO_BOOK_CHAPTER
                    else -> MediaMetadata.MEDIA_TYPE_NEWS
                }
            )
            .build()
        return MediaItemData.Builder(index)
            .setMediaItem(
                MediaItem.Builder()
                    .setMediaId("${speech.source}:$index")
                    .setMediaMetadata(metadata)
                    .build()
            )
            .build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (playWhenReady) playback.play() else playback.pause()
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        if (mediaItemIndex != C.INDEX_UNSET) playback.seekTo(mediaItemIndex)
        return Futures.immediateVoidFuture()
    }

    override fun handleStop(): ListenableFuture<*> {
        playback.close()
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> = Futures.immediateVoidFuture()

    private companion object {
        val COMMANDS: Player.Commands = Player.Commands.Builder()
            .addAll(
                Player.COMMAND_PLAY_PAUSE,
                Player.COMMAND_STOP,
                Player.COMMAND_SEEK_TO_NEXT,
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_PREVIOUS,
                Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_MEDIA_ITEM,
                Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                Player.COMMAND_GET_TIMELINE,
                Player.COMMAND_GET_METADATA,
                Player.COMMAND_RELEASE
            )
            .build()
    }
}
