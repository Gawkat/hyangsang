package dev.kettu.hyangsang.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.edit
import dev.kettu.hyangsang.DEBUG_PREFS
import dev.kettu.hyangsang.DEBUG_SUPERTONIC
import dev.kettu.hyangsang.HyangsangApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Sets stored settings from adb, for testing. Only in debug builds:
 *
 *     adb shell am broadcast -n dev.kettu.hyangsang.debug/dev.kettu.hyangsang.debug.DebugPrefsReceiver --ei default_feeds_seen 1
 *
 * Without an extra, the stored version is cleared, as for users from before it was stored.
 *
 * `--ez supertonic true` reads aloud with Supertonic, and `false` with the system engine again.
 * The model's files go in `no_backup/supertonic/<version>` of the app's data, unpacked from the
 * model zip (see SupertonicModel). What's being read stops, and the next listen uses the engine.
 */
class DebugPrefsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as HyangsangApplication
        if (intent.hasExtra(DEBUG_SUPERTONIC)) {
            val supertonic = intent.getBooleanExtra(DEBUG_SUPERTONIC, false)
            context.getSharedPreferences(DEBUG_PREFS, Context.MODE_PRIVATE).edit {
                putBoolean(DEBUG_SUPERTONIC, supertonic)
            }
            app.container.speechPlayback.close()
            Log.i(TAG, "Reading aloud with ${if (supertonic) "Supertonic" else "the system engine"}")
            return
        }

        val version = if (intent.hasExtra(DEFAULT_FEEDS_SEEN)) intent.getIntExtra(DEFAULT_FEEDS_SEEN, 0) else null
        val prefs = app.container.userPreferencesRepository
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                prefs.setDefaultFeedsSeen(version)
                Log.i(TAG, "default_feeds_seen set to ${version ?: "unset"}")
            } finally {
                pendingResult.finish()
            }
        }
    }

    private companion object {
        const val TAG = "DebugPrefsReceiver"
        const val DEFAULT_FEEDS_SEEN = "default_feeds_seen"
    }
}
