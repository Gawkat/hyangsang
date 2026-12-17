package dev.kettu.hyangsang.playback.supertonic

import android.content.Context
import android.media.AudioAttributes
import dev.kettu.hyangsang.data.prefs.SpeechQuality
import dev.kettu.hyangsang.playback.SpeechEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Reads a sample sentence in one of Supertonic's voices, so they can be compared in the settings.
 * It has an engine of its own, started on the first [play], so [close] it when it's no longer
 * shown. Only call it on the main thread.
 */
class VoicePreview(private val context: Context) {
    private val _playing = MutableStateFlow<String?>(null)

    /** The voice being read with, or about to be, or null when nothing is. */
    val playing: StateFlow<String?> = _playing.asStateFlow()

    private var engine: SupertonicEngine? = null
    private var ready = false
    private var quality = SpeechQuality.STANDARD
    private var rate = 1f

    private val listener = object : SpeechEngine.Listener {
        override fun onReady(voices: List<String>) {
            ready = voices.isNotEmpty()
            if (ready) speak() else _playing.value = null
        }

        override fun onStart(index: Int) = Unit

        override fun onDone(index: Int) {
            _playing.value = null
        }

        override fun onWord(index: Int, start: Int, end: Int) = Unit
    }

    /** Reads the sample with [voice], at [rate] and [quality], stopping what was read before. */
    fun play(voice: String, rate: Float, quality: SpeechQuality) {
        this.rate = rate
        this.quality = quality
        _playing.value = voice
        val engine = engine
        if (engine == null) {
            this.engine = SupertonicEngine(context, AUDIO_ATTRIBUTES).also { it.start(listener) }
        } else if (ready) {
            speak()
        }
    }

    fun stop() {
        engine?.stop()
        _playing.value = null
    }

    fun close() {
        engine?.shutdown()
        engine = null
        ready = false
        _playing.value = null
    }

    private fun speak() {
        val engine = engine ?: return
        val voice = _playing.value ?: return
        engine.setVoice(voice)
        engine.setRate(rate)
        engine.setQuality(quality)
        engine.speak(listOf(SpeechEngine.Utterance.Text(0, SAMPLE)))
    }

    private companion object {
        // The same in every language, as it's Korean that's read aloud
        const val SAMPLE = "안녕하세요. 오늘의 기사를 함께 읽어 볼까요?"

        val AUDIO_ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }
}
