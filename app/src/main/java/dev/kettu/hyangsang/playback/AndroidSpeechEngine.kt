package dev.kettu.hyangsang.playback

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log

private const val TAG = "AndroidSpeechEngine"

// The feature of the voice Google's engine lists for a language as a whole
private const val LEGACY_LANGUAGE_VOICE = "legacySetLanguageVoice"

/**
 * Speaks with the system's text-to-speech engine, using only its Korean voices that don't need
 * the network. Every utterance is queued with the engine at once, so it goes from one sentence to
 * the next without waiting on a callback.
 */
class AndroidSpeechEngine(
    context: Context,
    private val audioAttributes: AudioAttributes
) : SpeechEngine {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    private var tts: TextToSpeech? = null
    private var listener: SpeechEngine.Listener? = null
    private var voices: List<Voice> = emptyList()

    // Raised whenever the engine's queue is replaced, so callbacks from the old one are ignored
    private var generation = 0
    private var loggedRanges = false

    override fun start(listener: SpeechEngine.Listener) {
        if (tts != null) return
        this.listener = listener
        tts = TextToSpeech(appContext) { status -> main.post { onInit(status) } }
    }

    private fun onInit(initStatus: Int) {
        val engine = tts ?: return // Shut down meanwhile
        voices = if (initStatus == TextToSpeech.SUCCESS) offlineKoreanVoices(engine) else emptyList()
        Log.i(TAG, "Engine ${engine.defaultEngine}, init $initStatus, voices ${voices.map { it.name }}")
        if (voices.isNotEmpty()) {
            engine.setAudioAttributes(audioAttributes)
            engine.setOnUtteranceProgressListener(progressListener)
        }
        listener?.onReady(voices.map { it.name })
    }

    // Best first, and by name, so the order stays the same
    private fun offlineKoreanVoices(engine: TextToSpeech): List<Voice> {
        val all = try {
            engine.voices.orEmpty()
        } catch (e: Exception) {
            // Some engines throw here rather than return null
            Log.w(TAG, "Couldn't list voices", e)
            emptySet()
        }
        val offline = all.filter { voice ->
            voice.locale.language == "ko" &&
                    !voice.isNetworkConnectionRequired &&
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in voice.features
        }
        // Google's engine also lists the language as a voice, the same as one of the others
        val named = offline.filter { LEGACY_LANGUAGE_VOICE !in it.features }.ifEmpty { offline }
        return named.sortedWith(compareByDescending<Voice> { it.quality }.thenBy { it.name })
    }

    override fun setVoice(name: String) {
        val voice = voices.firstOrNull { it.name == name } ?: return
        tts?.voice = voice
    }

    override fun setRate(rate: Float) {
        tts?.setSpeechRate(rate)
    }

    override fun speak(utterances: List<SpeechEngine.Utterance>) {
        val engine = tts ?: return
        generation++
        engine.stop()
        for (utterance in utterances) {
            when (utterance) {
                is SpeechEngine.Utterance.Text ->
                    engine.speak(utterance.text, TextToSpeech.QUEUE_ADD, null, "$generation:${utterance.index}")

                // A silence still goes through the callbacks, so one that stands for a sentence
                // is reported like one
                is SpeechEngine.Utterance.Silence -> engine.playSilentUtterance(
                    utterance.millis,
                    TextToSpeech.QUEUE_ADD,
                    "$generation:${utterance.index ?: "pause"}"
                )
            }
        }
    }

    override fun stop() {
        generation++
        tts?.stop()
    }

    override fun shutdown() {
        generation++
        tts?.shutdown()
        tts = null
        listener = null
    }

    private fun onMain(utteranceId: String, action: (listener: SpeechEngine.Listener, index: Int) -> Unit) {
        val gen = utteranceId.substringBefore(':').toInt()
        // Silences that don't stand for a sentence aren't reported
        val index = utteranceId.substringAfter(':').toIntOrNull() ?: return
        main.post {
            val listener = listener
            if (gen == generation && listener != null) action(listener, index)
        }
    }

    // Called on the engine's binder thread
    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String) = onMain(utteranceId) { listener, index ->
            listener.onStart(index)
        }

        override fun onDone(utteranceId: String) = onMain(utteranceId) { listener, index ->
            listener.onDone(index)
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String) = onError(utteranceId, TextToSpeech.ERROR)

        override fun onError(utteranceId: String, errorCode: Int) {
            Log.w(TAG, "Couldn't speak $utteranceId: $errorCode")
            onDone(utteranceId)
        }

        override fun onRangeStart(utteranceId: String, start: Int, end: Int, frame: Int) {
            if (!loggedRanges) {
                loggedRanges = true
                Log.i(TAG, "The engine reports word ranges")
            }
            onMain(utteranceId) { listener, index -> listener.onWord(index, start, end) }
        }
    }
}
