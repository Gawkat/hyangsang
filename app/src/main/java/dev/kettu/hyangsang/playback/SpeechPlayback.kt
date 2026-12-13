package dev.kettu.hyangsang.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextRange
import androidx.core.content.ContextCompat
import dev.kettu.hyangsang.parser.ContentBlock
import dev.kettu.hyangsang.ui.reader.sentenceRanges
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

private const val TAG = "SpeechPlayback"

/** A sentence to read aloud: the content block it's in, its range in the block's text, and its text. */
@Immutable
data class SpokenSentence(val blockIndex: Int, val range: TextRange, val text: String)

/** The sentences of the blocks that are read aloud: paragraphs and headings. */
internal fun spokenSentences(blocks: List<ContentBlock>): List<SpokenSentence> =
    blocks.flatMapIndexed { index, block ->
        val text = when (block) {
            is ContentBlock.Text -> block.text
            is ContentBlock.Heading -> block.text
            else -> return@flatMapIndexed emptyList()
        }
        sentenceRanges(text).map { SpokenSentence(index, it, text.substring(it.start, it.end)) }
    }

/** What's being read aloud. [articleId] is null when nothing is. */
@Immutable
data class SpeechState(
    val articleId: Long? = null,
    val title: String = "",
    val source: String? = null,
    val sentences: List<SpokenSentence> = emptyList(),
    // The sentence being read, or the one reading resumes from. -1 once the end is reached
    val currentIndex: Int = -1,
    // The word being read, as a range in the current sentence's block, if the engine reports it
    val currentWord: TextRange? = null,
    // Whether the engine has reported the words it reads, which not every engine does
    val reportsWords: Boolean = false,
    // Whether reading is wanted, including while the engine is still starting
    val isPlaying: Boolean = false,
    val status: Status = Status.IDLE
) {
    enum class Status { IDLE, LOADING, READY, UNAVAILABLE }

    val current: SpokenSentence? get() = sentences.getOrNull(currentIndex)
}

/**
 * Reads an article aloud a sentence at a time with the system's text-to-speech engine, using
 * only a Korean voice that doesn't need the network. It lives as long as the app, so reading
 * carries on through screen rotation, other screens and the screen turning off, with
 * [SpeechService] keeping the app running and showing the media controls.
 *
 * Only call it on the main thread.
 */
class SpeechPlayback(context: Context) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    private val _state = MutableStateFlow(SpeechState())
    val state: StateFlow<SpeechState> = _state.asStateFlow()

    private var blocks: List<ContentBlock> = emptyList()
    private var tts: TextToSpeech? = null
    private var rate = 1f

    // Raised whenever the engine's queue is replaced, so callbacks from the old one are ignored
    private var generation = 0
    private var loggedRanges = false

    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val audioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    // Speech under other sounds is hard to follow, so reading pauses rather than ducks
    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(audioAttributes)
        .setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener(::onAudioFocusChange, main)
        .build()
    private var hasFocus = false
    private var resumeOnFocusGain = false

    // Headphones unplugged or disconnected: stop before the speaker takes over
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) pause()
        }
    }
    private var noisyRegistered = false

    /** Whether [blocks] are what's being read for [articleId]. */
    fun isReading(articleId: Long, blocks: List<ContentBlock>): Boolean =
        _state.value.articleId == articleId && this.blocks == blocks

    /**
     * Gets ready to read an article from the first sentence in or after [fromBlock], or from where
     * it was left if it's already the one being read.
     */
    fun open(
        articleId: Long,
        title: String,
        source: String?,
        blocks: List<ContentBlock>,
        fromBlock: Int,
        rate: Float
    ) {
        setRate(rate)
        if (isReading(articleId, blocks)) return

        stopSpeaking()
        this.blocks = blocks
        val sentences = spokenSentences(blocks)
        // A started engine is kept between articles, ready or not
        val status = if (tts != null) _state.value.status else SpeechState.Status.LOADING
        _state.value = SpeechState(
            articleId = articleId,
            title = title,
            source = source,
            sentences = sentences,
            currentIndex = sentences.indexOfFirst { it.blockIndex >= fromBlock }.coerceAtLeast(0),
            reportsWords = _state.value.reportsWords && tts != null,
            status = status
        )
        if (tts == null) tts = TextToSpeech(appContext) { status -> main.post { onInit(status) } }

        try {
            appContext.startService(Intent(appContext, SpeechService::class.java))
        } catch (e: IllegalStateException) {
            // Only when started from the background, which the reader never does
            Log.w(TAG, "Couldn't start the speech service", e)
        }
    }

    private fun onInit(initStatus: Int) {
        val engine = tts ?: return // Closed meanwhile
        val voice = if (initStatus == TextToSpeech.SUCCESS) offlineKoreanVoice(engine) else null
        Log.i(TAG, "Engine ${engine.defaultEngine}, init $initStatus, voice ${voice?.name}")
        if (voice == null) {
            _state.update { it.copy(status = SpeechState.Status.UNAVAILABLE, isPlaying = false) }
            return
        }
        engine.voice = voice
        engine.setAudioAttributes(audioAttributes)
        engine.setOnUtteranceProgressListener(progressListener)
        engine.setSpeechRate(rate)
        _state.update { it.copy(status = SpeechState.Status.READY) }
        if (_state.value.isPlaying) play()
    }

    private fun offlineKoreanVoice(engine: TextToSpeech): Voice? {
        val voices = try {
            engine.voices.orEmpty()
        } catch (e: Exception) {
            // Some engines throw here rather than return null
            Log.w(TAG, "Couldn't list voices", e)
            emptySet()
        }
        return voices
            .filter { voice ->
                voice.locale.language == "ko" &&
                        !voice.isNetworkConnectionRequired &&
                        TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in voice.features
            }
            .maxByOrNull { it.quality }
    }

    fun play() {
        val state = _state.value
        if (state.articleId == null || state.sentences.isEmpty()) return
        if (state.status == SpeechState.Status.UNAVAILABLE) return
        if (!requestFocus()) return
        if (state.status == SpeechState.Status.LOADING) {
            _state.update { it.copy(isPlaying = true) } // Starts once the engine is ready
            return
        }
        // Starts over after the last sentence
        speakFrom(if (state.currentIndex in state.sentences.indices) state.currentIndex else 0)
    }

    fun pause() {
        resumeOnFocusGain = false
        abandonFocus()
        pauseSpeaking()
    }

    fun next() = seekTo(_state.value.currentIndex + 1)

    fun previous() = seekTo(_state.value.currentIndex - 1)

    fun seekTo(index: Int) {
        val state = _state.value
        if (index !in state.sentences.indices) return
        if (state.isPlaying && state.status == SpeechState.Status.READY) {
            speakFrom(index)
        } else {
            _state.update { it.copy(currentIndex = index, currentWord = null) }
        }
    }

    /**
     * Sets how fast to read, as a multiple of the normal rate. The engine takes the rate when a
     * sentence is queued, so the sentence being read starts over at the new one.
     */
    fun setRate(rate: Float) {
        if (rate == this.rate) return
        this.rate = rate
        val engine = tts ?: return
        if (_state.value.status != SpeechState.Status.READY) return
        engine.setSpeechRate(rate)
        if (_state.value.isPlaying) speakFrom(_state.value.currentIndex)
    }

    /** Stops reading and lets the engine go. */
    fun close() {
        pause()
        tts?.shutdown()
        tts = null
        blocks = emptyList()
        _state.value = SpeechState()
    }

    private fun speakFrom(index: Int) {
        val engine = tts ?: return
        generation++
        engine.stop()
        _state.update { it.copy(currentIndex = index, currentWord = null, isPlaying = true) }
        registerNoisyReceiver()
        // The whole rest of the article is queued, so the engine goes from one sentence to the
        // next without waiting on a callback
        val sentences = _state.value.sentences
        for (i in index until sentences.size) {
            engine.speak(sentences[i].text, TextToSpeech.QUEUE_ADD, null, "$generation:$i")
        }
    }

    private fun pauseSpeaking() {
        stopSpeaking()
        _state.update { it.copy(isPlaying = false, currentWord = null) }
    }

    private fun stopSpeaking() {
        generation++
        tts?.stop()
        unregisterNoisyReceiver()
    }

    private fun onFinished() {
        resumeOnFocusGain = false
        abandonFocus()
        unregisterNoisyReceiver()
        _state.update { it.copy(isPlaying = false, currentIndex = -1, currentWord = null) }
    }

    private fun requestFocus(): Boolean {
        if (!hasFocus) {
            hasFocus = audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        return hasFocus
    }

    private fun abandonFocus() {
        if (!hasFocus) return
        audioManager.abandonAudioFocusRequest(focusRequest)
        hasFocus = false
    }

    private fun onAudioFocusChange(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> if (resumeOnFocusGain) {
                resumeOnFocusGain = false
                play()
            }

            // A call or a navigation prompt: carry on after it
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> if (_state.value.isPlaying) {
                resumeOnFocusGain = true
                pauseSpeaking()
            }

            // Another app started playing
            AudioManager.AUDIOFOCUS_LOSS -> {
                hasFocus = false
                resumeOnFocusGain = false
                pauseSpeaking()
            }
        }
    }

    private fun registerNoisyReceiver() {
        if (noisyRegistered) return
        ContextCompat.registerReceiver(
            appContext,
            noisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        noisyRegistered = true
    }

    private fun unregisterNoisyReceiver() {
        if (!noisyRegistered) return
        appContext.unregisterReceiver(noisyReceiver)
        noisyRegistered = false
    }

    private fun onMain(utteranceId: String, action: (index: Int) -> Unit) {
        val (gen, index) = utteranceId.split(':').map { it.toInt() }
        main.post { if (gen == generation) action(index) }
    }

    // Called on the engine's binder thread
    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String) = onMain(utteranceId) { index ->
            _state.update { it.copy(currentIndex = index, currentWord = null) }
        }

        override fun onDone(utteranceId: String) = onMain(utteranceId) { index ->
            if (index == _state.value.sentences.lastIndex) onFinished()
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
            onMain(utteranceId) { index ->
                _state.update { state ->
                    val offset = state.sentences.getOrNull(index)?.range?.start ?: return@update state
                    state.copy(currentWord = TextRange(offset + start, offset + end), reportsWords = true)
                }
            }
        }
    }
}
