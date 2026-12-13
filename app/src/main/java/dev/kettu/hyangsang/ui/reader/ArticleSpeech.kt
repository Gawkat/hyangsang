package dev.kettu.hyangsang.ui.reader

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import dev.kettu.hyangsang.parser.ContentBlock

private const val TAG = "ArticleSpeech"

/** A sentence to read aloud, by the content block it's in and its range in the block's text. */
@Immutable
data class SpokenSentence(val blockIndex: Int, val range: TextRange)

/** The sentences of the blocks that are read aloud: paragraphs and headings. */
internal fun spokenSentences(blocks: List<ContentBlock>): List<SpokenSentence> =
    blocks.flatMapIndexed { index, block ->
        val text = when (block) {
            is ContentBlock.Text -> block.text
            is ContentBlock.Heading -> block.text
            else -> return@flatMapIndexed emptyList()
        }
        sentenceRanges(text).map { SpokenSentence(index, it) }
    }

private fun ContentBlock.spokenText(): String = when (this) {
    is ContentBlock.Text -> text
    is ContentBlock.Heading -> text
    else -> ""
}

/**
 * Reads content blocks aloud a sentence at a time with the system's text-to-speech engine, using
 * only a Korean voice that doesn't need the network. [current] is the sentence being read, or
 * the one reading resumes from, and [currentWord] the word within it, if the engine reports it.
 */
@Stable
class ArticleSpeech(context: Context, private val blocks: List<ContentBlock>) {
    enum class Status { LOADING, READY, UNAVAILABLE }

    val sentences = spokenSentences(blocks)

    var status by mutableStateOf(Status.LOADING)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    private var currentIndex by mutableIntStateOf(-1)

    val current: SpokenSentence? get() = sentences.getOrNull(currentIndex)

    /** The word being spoken, as a range in the current sentence's block. */
    var currentWord by mutableStateOf<TextRange?>(null)
        private set

    private val main = Handler(Looper.getMainLooper())

    // Raised whenever the queue is replaced, so callbacks from the old one are ignored
    private var generation = 0
    private var startWhenReady = false
    private var rate = 1f
    private var loggedRanges = false

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { initStatus ->
        main.post { onInit(initStatus) }
    }

    private fun onInit(initStatus: Int) {
        if (status != Status.LOADING) return // Already shut down
        val voice = if (initStatus == TextToSpeech.SUCCESS) offlineKoreanVoice() else null
        Log.i(TAG, "Engine ${tts.defaultEngine}, init $initStatus, voice ${voice?.name}")
        if (voice == null) {
            status = Status.UNAVAILABLE
            return
        }
        tts.voice = voice
        tts.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        tts.setOnUtteranceProgressListener(progressListener)
        tts.setSpeechRate(rate)
        status = Status.READY
        if (startWhenReady) play()
    }

    private fun offlineKoreanVoice(): Voice? {
        val voices = try {
            tts.voices.orEmpty()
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

    /** Where reading starts if it hasn't yet: the first sentence in or after [blockIndex]. */
    fun startFrom(blockIndex: Int) {
        if (currentIndex >= 0) return
        currentIndex = sentences.indexOfFirst { it.blockIndex >= blockIndex }.coerceAtLeast(0)
    }

    fun play() {
        if (sentences.isEmpty()) return
        if (status != Status.READY) {
            startWhenReady = true
            return
        }
        // Starts over after the last sentence
        speakFrom(if (currentIndex in sentences.indices) currentIndex else 0)
    }

    fun pause() {
        startWhenReady = false
        if (!isPlaying) return
        generation++
        tts.stop()
        isPlaying = false
        currentWord = null
    }

    /**
     * Sets how fast to read, as a multiple of the normal rate. The engine takes the rate when a
     * sentence is queued, so the sentence being read starts over at the new one.
     */
    fun setRate(rate: Float) {
        if (rate == this.rate) return
        this.rate = rate
        if (status != Status.READY) return
        tts.setSpeechRate(rate)
        if (isPlaying) speakFrom(currentIndex)
    }

    fun next() = moveTo(currentIndex + 1)

    fun previous() = moveTo(currentIndex - 1)

    private fun moveTo(index: Int) {
        if (index !in sentences.indices) return
        if (isPlaying) speakFrom(index) else currentIndex = index
    }

    private fun speakFrom(index: Int) {
        generation++
        tts.stop()
        currentIndex = index
        currentWord = null
        isPlaying = true
        // The whole rest of the article is queued, so the engine goes from one sentence to the
        // next without waiting on a callback
        for (i in index until sentences.size) {
            val sentence = sentences[i]
            val text = blocks[sentence.blockIndex].spokenText()
                .substring(sentence.range.start, sentence.range.end)
            tts.speak(text, TextToSpeech.QUEUE_ADD, null, "$generation:$i")
        }
    }

    fun shutdown() {
        generation++
        startWhenReady = false
        status = Status.UNAVAILABLE
        tts.stop()
        tts.shutdown()
    }

    private fun onMain(utteranceId: String, action: (index: Int) -> Unit) {
        val (gen, index) = utteranceId.split(':').map { it.toInt() }
        main.post { if (gen == generation) action(index) }
    }

    // Called on the engine's binder thread
    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String) = onMain(utteranceId) { index ->
            currentIndex = index
            currentWord = null
        }

        override fun onDone(utteranceId: String) = onMain(utteranceId) { index ->
            if (index == sentences.lastIndex) {
                isPlaying = false
                currentIndex = -1
                currentWord = null
            }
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
                val offset = sentences[index].range.start
                currentWord = TextRange(offset + start, offset + end)
            }
        }
    }
}

/** An [ArticleSpeech] for [blocks], shut down when it leaves the composition. */
@Composable
fun rememberArticleSpeech(blocks: List<ContentBlock>): ArticleSpeech {
    val context = LocalContext.current
    val speech = remember(blocks) { ArticleSpeech(context, blocks) }
    DisposableEffect(speech) {
        onDispose { speech.shutdown() }
    }
    return speech
}
