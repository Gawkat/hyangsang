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
        // Back to the app, where the reader still shows the article
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val session = MediaSession.Builder(this, player)
            .setSessionActivity(openApp)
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
}
