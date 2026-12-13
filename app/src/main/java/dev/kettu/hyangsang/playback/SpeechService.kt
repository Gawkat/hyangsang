package dev.kettu.hyangsang.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import dev.kettu.hyangsang.HyangsangApplication
import dev.kettu.hyangsang.MainActivity
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps reading aloud going while the app isn't on screen, and shows its controls in the
 * notification and on the lock screen. [SpeechPlayback] does the reading; this only runs while
 * an article is open for it, and stops once it's closed.
 */
class SpeechService : MediaSessionService() {
    private val scope = MainScope()
    private var session: MediaSession? = null
    private val playback: SpeechPlayback
        get() = (application as HyangsangApplication).container.speechPlayback

    override fun onCreate() {
        super.onCreate()
        val player = SpeechPlayer(playback, mainLooper)
        // Tapping the controls opens the article being read in the reader
        val openArticle = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).setAction(ACTION_OPEN_READING),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val session = MediaSession.Builder(this, player)
            .setSessionActivity(openArticle)
            .build()
        this.session = session
        addSession(session)

        scope.launch {
            // The word being read changes often, and only matters to the controls when it starts
            // a new phrase of the title
            playback.state
                .map { it.copy(currentWord = null) to spokenTitle(it) }
                .distinctUntilChanged()
                .collect { (state, _) ->
                    player.refresh()
                    if (state.articleId == null) stopSelf()
                }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping the app away while reading carries on, as with music. Otherwise it's done
        if (!playback.state.value.isPlaying) {
            playback.close()
            stopSelf()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    companion object {
        /** Opens the article being read aloud, if there still is one. */
        const val ACTION_OPEN_READING = "dev.kettu.hyangsang.action.OPEN_READING"
    }
}
