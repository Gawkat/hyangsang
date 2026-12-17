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
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextRange
import androidx.core.content.ContextCompat
import dev.kettu.hyangsang.data.prefs.SpeechQuality
import dev.kettu.hyangsang.parser.ContentBlock
import dev.kettu.hyangsang.ui.reader.sentenceRanges
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val TAG = "SpeechPlayback"

/** The block index of an item's heading, which is read before its first block. */
const val HEADING_BLOCK = -1

// The silence before going on to the next item, such as a book's next chapter
private const val NEXT_ITEM_PAUSE_MILLIS = 1500L

// The silence after a heading, before the text under it
private const val HEADING_PAUSE_MILLIS = 600L

/** A sentence to read aloud: the content block it's in, its range in the block's text, and its text. */
@Immutable
data class SpokenSentence(val blockIndex: Int, val range: TextRange, val text: String)

/**
 * The sentences of the blocks that are read aloud: paragraphs and headings, after [heading], which
 * is in [HEADING_BLOCK].
 */
internal fun spokenSentences(blocks: List<ContentBlock>, heading: String? = null): List<SpokenSentence> =
    headingSentences(heading) + blocks.flatMapIndexed { index, block ->
        val text = when (block) {
            is ContentBlock.Text -> block.text
            is ContentBlock.Heading -> block.text
            else -> return@flatMapIndexed emptyList()
        }
        sentenceRanges(text).map { SpokenSentence(index, it, text.substring(it.start, it.end)) }
    }

/**
 * The index of the sentence at [offset] in the block at [blockIndex]. Between sentences, it's the
 * one before, and before the first, the first. -1 when nothing in the block is read.
 */
internal fun sentenceIndexAt(sentences: List<SpokenSentence>, blockIndex: Int, offset: Int): Int {
    var found = -1
    for (i in sentences.indices) {
        val sentence = sentences[i]
        if (sentence.blockIndex != blockIndex) {
            if (found >= 0) break
            continue
        }
        if (found >= 0 && sentence.range.start > offset) break
        found = i
    }
    return found
}

private fun headingSentences(heading: String?): List<SpokenSentence> {
    if (heading.isNullOrBlank()) return emptyList()
    return sentenceRanges(heading).map { SpokenSentence(HEADING_BLOCK, it, heading.substring(it.start, it.end)) }
}

/** What's read aloud: an article, or a chapter of a book. */
sealed interface SpeechSource {
    data class Article(val id: Long) : SpeechSource
    data class BookChapter(val bookId: Long, val chapterIndex: Int) : SpeechSource
}

/**
 * Something to read aloud: its [title] and [subtitle] for the media controls, its content, a
 * [heading] read before the content when reading starts from it, such as a chapter's title, and
 * how to load what's read after it, such as a book's next chapter.
 */
class SpeechItem(
    val source: SpeechSource,
    val title: String,
    val subtitle: String?,
    val blocks: List<ContentBlock>,
    val heading: String? = null,
    val next: (suspend () -> SpeechItem?)? = null
)

/** What's being read aloud. [source] is null when nothing is. */
@Immutable
data class SpeechState(
    val source: SpeechSource? = null,
    val title: String = "",
    val subtitle: String? = null,
    val sentences: List<SpokenSentence> = emptyList(),
    // The sentence being read, or the one reading resumes from. -1 once the end is reached
    val currentIndex: Int = -1,
    // The word being read, as a range in the current sentence's block, if the engine reports it
    val currentWord: TextRange? = null,
    // Whether the engine has reported the words it reads, which not every engine does
    val reportsWords: Boolean = false,
    // Whether reading is wanted, including while the engine is still starting
    val isPlaying: Boolean = false,
    // The names of the Korean voices that work offline, in the order to offer them, once the
    // engine is ready, and the one reading
    val voices: List<String> = emptyList(),
    val voice: String? = null,
    val status: Status = Status.IDLE,
    // Whether the chosen engine couldn't read, so the system's engine reads instead
    val fellBack: Boolean = false
) {
    enum class Status { IDLE, LOADING, READY, UNAVAILABLE }

    val current: SpokenSentence? get() = sentences.getOrNull(currentIndex)
}

/**
 * Reads an article or a book chapter aloud a sentence at a time with a [SpeechEngine], by default
 * the system's text-to-speech engine. It lives as long as the app, so reading
 * carries on through screen rotation, other screens and the screen turning off, with
 * [SpeechService] keeping the app running and showing the media controls. Once the end is
 * reached, it goes on to what the item gives as next, so a book is read chapter after chapter.
 *
 * Only call it on the main thread.
 */
class SpeechPlayback(
    context: Context,
    private val createEngine: (Context, AudioAttributes) -> SpeechEngine = ::AndroidSpeechEngine
) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val scope = MainScope()

    private val _state = MutableStateFlow(SpeechState())
    val state: StateFlow<SpeechState> = _state.asStateFlow()

    private var blocks: List<ContentBlock> = emptyList()
    private var next: (suspend () -> SpeechItem?)? = null
    private var loadingNext: Job? = null
    private var engine: SpeechEngine? = null
    private var rate = 1f
    private var quality = SpeechQuality.STANDARD
    private var voices: List<String> = emptyList()
    // The name of the voice to read with, or null for the first of voices
    private var preferredVoice: String? = null

    // The sentences as they're read, made from the sentences in spokenFor when one is first needed
    private var spokenFor: List<SpokenSentence>? = null
    private var spokenTexts: Array<SpeechText?> = emptyArray()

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

    /** Whether [blocks] are what's being read for [source]. */
    fun isReading(source: SpeechSource, blocks: List<ContentBlock>): Boolean =
        _state.value.source == source && this.blocks == blocks

    /**
     * Gets ready to read [item] from the first sentence in or after [fromBlock], or from where
     * it was left if it's already the one being read. [HEADING_BLOCK] starts from its heading.
     */
    fun open(item: SpeechItem, fromBlock: Int, rate: Float, voice: String? = preferredVoice) {
        setRate(rate)
        setVoice(voice)
        if (isReading(item.source, item.blocks)) return

        stopSpeaking()
        loadingNext?.cancel()
        loadingNext = null
        blocks = item.blocks
        next = item.next
        val sentences = spokenSentences(item.blocks, item.heading)
        // A started engine is kept between articles, ready or not
        val started = engine != null
        val status = if (started) _state.value.status else SpeechState.Status.LOADING
        _state.value = SpeechState(
            source = item.source,
            title = item.title,
            subtitle = item.subtitle,
            sentences = sentences,
            currentIndex = sentences.indexOfFirst { it.blockIndex >= fromBlock }.coerceAtLeast(0),
            reportsWords = _state.value.reportsWords && started,
            voices = if (started) _state.value.voices else emptyList(),
            voice = if (started) _state.value.voice else null,
            status = status,
            fellBack = _state.value.fellBack && started
        )
        if (!started) engine = createEngine(appContext, audioAttributes).also { it.start(engineListener) }

        try {
            appContext.startService(Intent(appContext, SpeechService::class.java))
        } catch (e: IllegalStateException) {
            // Only when started from the background, which the reader never does
            Log.w(TAG, "Couldn't start the speech service", e)
        }
    }

    private fun onEngineReady(engine: SpeechEngine, voices: List<String>) {
        this.voices = voices
        if (voices.isEmpty()) {
            _state.update { it.copy(status = SpeechState.Status.UNAVAILABLE, isPlaying = false) }
            return
        }
        applyVoice(engine)
        engine.setRate(rate)
        engine.setQuality(quality)
        _state.update { it.copy(status = SpeechState.Status.READY, voices = voices) }
        if (_state.value.isPlaying) play()
    }

    // The preferred voice, or the first if it's gone, such as after the engine was changed
    private fun applyVoice(engine: SpeechEngine) {
        val voice = preferredVoice?.takeIf { it in voices } ?: voices.first()
        engine.setVoice(voice)
        _state.update { it.copy(voice = voice) }
    }

    fun play() = play(pauseMillis = 0)

    // Starts reading after a silence of pauseMillis, which only applies when the engine is ready
    private fun play(pauseMillis: Long) {
        val state = _state.value
        if (state.source == null || state.sentences.isEmpty()) return
        if (state.status == SpeechState.Status.UNAVAILABLE) return
        if (!requestFocus()) return
        if (state.status == SpeechState.Status.LOADING) {
            _state.update { it.copy(isPlaying = true) } // Starts once the engine is ready
            return
        }
        // Starts over after the last sentence
        speakFrom(if (state.currentIndex in state.sentences.indices) state.currentIndex else 0, pauseMillis)
    }

    /**
     * Reads from the sentence at [offset] in the block at [blockIndex] of what's open, as
     * [sentenceIndexAt] finds it.
     */
    fun playFrom(blockIndex: Int, offset: Int) {
        val index = sentenceIndexAt(_state.value.sentences, blockIndex, offset)
        if (index < 0) return
        _state.update { it.copy(currentIndex = index, currentWord = null) }
        play()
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
        val engine = engine ?: return
        if (_state.value.status != SpeechState.Status.READY) return
        engine.setRate(rate)
        if (_state.value.isPlaying) speakFrom(_state.value.currentIndex)
    }

    /**
     * Sets how carefully the engine makes speech, for engines that have levels to choose from.
     * The sentence being read starts over at the new level.
     */
    fun setQuality(quality: SpeechQuality) {
        if (quality == this.quality) return
        this.quality = quality
        val engine = engine ?: return
        if (_state.value.status != SpeechState.Status.READY) return
        engine.setQuality(quality)
        if (_state.value.isPlaying) speakFrom(_state.value.currentIndex)
    }

    /**
     * Sets the voice to read with, by name, or null for the default. The sentence being read
     * starts over in the new voice.
     */
    fun setVoice(name: String?) {
        if (name == preferredVoice) return
        preferredVoice = name
        val engine = engine ?: return
        if (_state.value.status != SpeechState.Status.READY) return
        val before = _state.value.voice
        applyVoice(engine)
        if (_state.value.isPlaying && _state.value.voice != before) speakFrom(_state.value.currentIndex)
    }

    /**
     * Lets the engine go and starts a new one, such as after the engine was changed in the
     * settings. Reading carries on from the sentence it was at, once the new engine is ready.
     */
    fun changeEngine() {
        val old = engine ?: return
        old.shutdown()
        unregisterNoisyReceiver()
        voices = emptyList()
        _state.update {
            it.copy(
                currentWord = null,
                reportsWords = false,
                voices = emptyList(),
                voice = null,
                status = SpeechState.Status.LOADING,
                fellBack = false
            )
        }
        engine = createEngine(appContext, audioAttributes).also { it.start(engineListener) }
    }

    /** Stops reading and lets the engine go. */
    fun close() {
        pause()
        engine?.shutdown()
        engine = null
        blocks = emptyList()
        next = null
        loadingNext?.cancel()
        loadingNext = null
        _state.value = SpeechState()
    }

    private fun speakFrom(index: Int, pauseMillis: Long = 0) {
        val engine = engine ?: return
        _state.update { it.copy(currentIndex = index, currentWord = null, isPlaying = true) }
        registerNoisyReceiver()
        // The whole rest of the article is queued, so the engine can go from one sentence to the
        // next without waiting
        val utterances = mutableListOf<SpeechEngine.Utterance>()
        if (pauseMillis > 0) utterances += SpeechEngine.Utterance.Silence(pauseMillis)
        val sentences = _state.value.sentences
        for (i in index until sentences.size) {
            val text = spokenText(sentences, i)?.text ?: continue
            // Nothing left to say, such as an email address on its own, is a silence that still
            // goes through the callbacks, so reading carries on past it
            utterances += if (text.isBlank()) {
                SpeechEngine.Utterance.Silence(1, index = i)
            } else {
                SpeechEngine.Utterance.Text(i, text)
            }
            val beforeText = sentences[i].blockIndex == HEADING_BLOCK &&
                sentences.getOrNull(i + 1)?.blockIndex?.let { it != HEADING_BLOCK } == true
            if (beforeText) utterances += SpeechEngine.Utterance.Silence(HEADING_PAUSE_MILLIS)
        }
        engine.speak(utterances)
    }

    private fun spokenText(sentences: List<SpokenSentence>, index: Int): SpeechText? {
        if (spokenFor !== sentences) {
            spokenFor = sentences
            spokenTexts = arrayOfNulls(sentences.size)
        }
        if (index !in sentences.indices) return null
        return spokenTexts[index] ?: speechText(sentences[index].text).also { spokenTexts[index] = it }
    }

    private fun pauseSpeaking() {
        stopSpeaking()
        _state.update { it.copy(isPlaying = false, currentWord = null) }
    }

    private fun stopSpeaking() {
        engine?.stop()
        unregisterNoisyReceiver()
    }

    private fun onFinished() {
        val loadNext = next
        if (loadNext != null) {
            continueWith(loadNext)
            return
        }
        stopAtEnd()
    }

    // Reads what comes next, as the same listening carries on
    private fun continueWith(loadNext: suspend () -> SpeechItem?) {
        val from = _state.value.source
        loadingNext = scope.launch {
            val item = try {
                // Skipping what has nothing to read, such as a chapter of pictures
                var item = loadNext()
                while (item != null && spokenSentences(item.blocks).isEmpty()) item = item.next?.invoke()
                item
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't load what's read next", e)
                null
            }
            loadingNext = null
            // Paused, stopped or something else opened meanwhile
            val state = _state.value
            if (state.source != from || !state.isPlaying) return@launch
            if (item == null) {
                stopAtEnd()
                return@launch
            }
            open(item, fromBlock = HEADING_BLOCK, rate = rate, voice = preferredVoice)
            play(NEXT_ITEM_PAUSE_MILLIS)
        }
    }

    private fun stopAtEnd() {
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

    private val engineListener = object : SpeechEngine.Listener {
        override fun onReady(voices: List<String>) {
            val engine = engine ?: return // Closed meanwhile
            onEngineReady(engine, voices)
        }

        override fun onFallback() {
            voices = emptyList()
            _state.update {
                it.copy(
                    currentWord = null,
                    reportsWords = false,
                    voices = emptyList(),
                    voice = null,
                    status = SpeechState.Status.LOADING,
                    fellBack = true
                )
            }
        }

        override fun onStart(index: Int) {
            _state.update { it.copy(currentIndex = index, currentWord = null) }
        }

        override fun onDone(index: Int) {
            if (index == _state.value.sentences.lastIndex) onFinished()
        }

        override fun onWord(index: Int, start: Int, end: Int) {
            _state.update { state ->
                val offset = state.sentences.getOrNull(index)?.range?.start ?: return@update state
                val word = spokenText(state.sentences, index)?.originalRange(start, end) ?: return@update state
                state.copy(currentWord = TextRange(offset + word.start, offset + word.end), reportsWords = true)
            }
        }
    }
}
