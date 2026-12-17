package dev.kettu.hyangsang.playback.supertonic

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import dev.kettu.hyangsang.data.prefs.SpeechQuality
import dev.kettu.hyangsang.playback.SpeechEngine
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.concurrent.thread

private const val TAG = "SupertonicEngine"

/**
 * Speaks with the Supertonic model, run in the app rather than through Android's text-to-speech
 * framework, so it can make several sentences ahead and time the words itself.
 *
 * Three threads take part: one makes the audio a piece at a time, at a low priority so the app
 * stays smooth, and keeps [AudioQueue]'s worth ahead of the listener. Another writes it to an
 * [AudioTrack]. The main thread follows the track's position and reports each sentence and word
 * as it's heard.
 *
 * The model is loaded when the engine starts and let go once nothing has been read for a
 * minute. While a piece is made, the engine keeps the phone awake: with the screen off, the
 * phone would otherwise sleep between sentences when the next one isn't ready.
 */
class SupertonicEngine(
    context: Context,
    private val audioAttributes: AudioAttributes,
    private val dir: File = SupertonicModel.dir(context)
) : SpeechEngine {
    private val main = Handler(Looper.getMainLooper())
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            runnable.run()
        }, "supertonic")
    }
    private val wakeLock = context.applicationContext.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Hyangsang:supertonic")
        .apply { setReferenceCounted(false) }

    // Only on the worker thread
    private var model: Supertonic? = null
    private val styles = HashMap<String, Supertonic.Style>()

    // Pieces made lately, so pausing, or skipping to a sentence that was already made, doesn't
    // make it again
    private val made = LinkedHashMap<Piece, Made>(16, 0.75f, true)
    private var madeFrames = 0L

    private data class Piece(val text: String, val range: IntRange, val voice: String, val speed: Float, val steps: Int)

    private class Made(val samples: FloatArray, val words: List<WordTiming>)

    @Volatile
    private var sampleRate = DEFAULT_SAMPLE_RATE

    // Only on the main thread
    private var listener: SpeechEngine.Listener? = null
    private var voices: List<String> = emptyList()
    private var voice: String? = null
    private var rate = 1f
    private var steps = STANDARD_STEPS
    private var playing: Playing? = null
    private var isShutDown = false

    override fun start(listener: SpeechEngine.Listener) {
        if (this.listener != null || isShutDown) return
        this.listener = listener
        worker.execute {
            val voices = try {
                if (SupertonicModel.isSupported() && SupertonicModel.isInstalled(dir)) {
                    loadModel()
                    SupertonicModel.voices(dir)
                } else {
                    Log.i(TAG, "No Supertonic model in $dir, or not supported here")
                    emptyList()
                }
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't load Supertonic", e)
                emptyList()
            }
            main.post {
                if (isShutDown) return@post
                this.voices = voices
                if (voice !in voices) voice = voices.firstOrNull()
                listener.onReady(voices)
                scheduleUnload()
            }
        }
    }

    override fun setVoice(name: String) {
        if (name in voices) voice = name
    }

    override fun setRate(rate: Float) {
        this.rate = rate
    }

    override fun setQuality(quality: SpeechQuality) {
        steps = if (quality == SpeechQuality.HIGH) HIGH_STEPS else STANDARD_STEPS
    }

    override fun speak(utterances: List<SpeechEngine.Utterance>) {
        val voice = voice ?: return
        stopPlaying()
        main.removeCallbacks(unload)
        // The model reads a little slowly at its own speed
        val session = Playing(utterances, voice, SPEED * rate, steps)
        playing = session
        worker.execute { generate(session) }
        thread(name = "supertonic-player") { play(session) }
        main.post(session.ticker)
    }

    override fun stop() {
        stopPlaying()
        scheduleUnload()
    }

    override fun shutdown() {
        if (isShutDown) return
        isShutDown = true
        stopPlaying()
        listener = null
        main.removeCallbacks(unload)
        worker.execute { unloadModel() }
        worker.shutdown()
    }

    private fun stopPlaying() {
        val session = playing ?: return
        playing = null
        session.cancel()
    }

    private fun scheduleUnload() {
        main.removeCallbacks(unload)
        main.postDelayed(unload, UNLOAD_AFTER_MILLIS)
    }

    private val unload = Runnable {
        if (playing == null && !isShutDown) worker.execute { unloadModel() }
    }

    // The worker thread's

    private fun loadModel(): Supertonic {
        model?.let { return it }
        val start = SystemClock.elapsedRealtime()
        return Supertonic.load(dir).also {
            model = it
            sampleRate = it.sampleRate
            Log.i(TAG, "Loaded in ${SystemClock.elapsedRealtime() - start} ms")
        }
    }

    private fun unloadModel() {
        made.clear()
        madeFrames = 0
        if (model == null) return
        styles.values.forEach { it.close() }
        styles.clear()
        model?.close()
        model = null
        Log.i(TAG, "Unloaded")
    }

    private fun generate(session: Playing) {
        if (session.cancelled) return
        wakeLock.acquire(WAKE_LOCK_TIMEOUT_MILLIS)
        try {
            val model: Supertonic
            val style: Supertonic.Style
            try {
                model = loadModel()
                style = styles.getOrPut(session.voice) { model.loadStyle(SupertonicModel.voiceFile(dir, session.voice)) }
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't load Supertonic", e)
                main.post { if (playing === session) onFailed() }
                return
            }
            for (utterance in session.utterances) {
                if (!awaitRoom(session)) return
                when (utterance) {
                    is SpeechEngine.Utterance.Text -> if (!generateText(session, model, style, utterance)) return
                    is SpeechEngine.Utterance.Silence -> {
                        val frames = (utterance.millis * model.sampleRate / 1000).toInt().coerceAtLeast(1)
                        val sentence = utterance.index != null
                        session.queue.put(AudioQueue.Item(FloatArray(frames), utterance.index, sentence, sentence))
                    }
                }
            }
        } finally {
            session.queue.finish()
            wakeLock.release()
        }
    }

    // Waits for room in the queue, letting the phone sleep meanwhile. False once stopped.
    private fun awaitRoom(session: Playing): Boolean {
        if (!session.queue.hasRoom()) wakeLock.release()
        if (!session.queue.awaitRoom()) return false
        wakeLock.acquire(WAKE_LOCK_TIMEOUT_MILLIS)
        return true
    }

    // Makes a sentence's pieces. False once stopped.
    private fun generateText(
        session: Playing,
        model: Supertonic,
        style: Supertonic.Style,
        utterance: SpeechEngine.Utterance.Text
    ): Boolean {
        val pieces = SupertonicText.pieces(utterance.text)
        if (pieces.isEmpty()) {
            session.queue.put(AudioQueue.Item(FloatArray(1), utterance.index, startsSentence = true, endsSentence = true))
            return true
        }
        for ((i, range) in pieces.withIndex()) {
            if (i > 0 && !awaitRoom(session)) return false
            val key = Piece(utterance.text, range, session.voice, session.speed, session.steps)
            made[key]?.let {
                val item = AudioQueue.Item(it.samples, utterance.index, i == 0, i == pieces.lastIndex, it.words)
                if (!session.queue.put(item)) return false
                continue
            }
            val start = SystemClock.elapsedRealtime()
            val audio = try {
                model.synthesize(
                    SupertonicText.prepare(utterance.text.substring(range.first, range.last + 1)),
                    style,
                    session.speed,
                    session.steps
                ) { session.cancelled } ?: return false
            } catch (e: Exception) {
                // Skipped, as the system engine skips a sentence it can't read
                Log.w(TAG, "Couldn't read sentence ${utterance.index}", e)
                FloatArray(1)
            }
            val trimmed = SupertonicAudio.trim(audio, model.sampleRate)
            val words = SupertonicAudio.words(utterance.text, trimmed, model.sampleRate, range)
            Log.d(TAG, "Sentence ${utterance.index} piece $i: ${range.last - range.first + 1} chars in " +
                    "${SystemClock.elapsedRealtime() - start} ms for ${trimmed.size * 1000L / model.sampleRate} ms")
            remember(key, Made(trimmed, words))
            val item = AudioQueue.Item(trimmed, utterance.index, i == 0, i == pieces.lastIndex, words)
            if (!session.queue.put(item)) return false
        }
        return true
    }

    private fun remember(key: Piece, piece: Made) {
        made.put(key, piece)?.let { madeFrames -= it.samples.size }
        madeFrames += piece.samples.size
        val iterator = made.values.iterator()
        while (madeFrames > CACHE_SECONDS * sampleRate && iterator.hasNext()) {
            madeFrames -= iterator.next().samples.size
            iterator.remove()
        }
    }

    // The player thread's

    private fun play(session: Playing) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        try {
            // The first item decides the sample rate, as the model is loaded by then
            var item = session.queue.take() ?: run {
                session.endFrame = 0 // Nothing to read
                return
            }
            val track = session.open(sampleRate) ?: return
            var written = 0L
            while (true) {
                val index = item.index
                if (index != null && item.startsSentence) session.events += Event(written, index, Event.START)
                if (index != null) {
                    for (word in item.words) session.events += Event(written + word.frame, index, Event.WORD, word.start, word.end)
                }
                if (!write(session, track, item.samples)) return
                written += item.samples.size
                if (index != null && item.endsSentence) session.events += Event(written, index, Event.DONE)
                item = session.queue.take() ?: break
            }
            if (session.cancelled) return
            // What's written only plays out once the track's buffer is full, so silence follows
            session.endFrame = written
            write(session, track, FloatArray(track.bufferSizeInFrames))
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't play", e)
            main.post { if (playing === session) onFailed() }
        }
    }

    private fun write(session: Playing, track: AudioTrack, samples: FloatArray): Boolean {
        var offset = 0
        while (offset < samples.size) {
            if (session.cancelled) return false
            val count = track.write(samples, offset, minOf(WRITE_FRAMES, samples.size - offset), AudioTrack.WRITE_BLOCKING)
            if (count < 0) {
                Log.w(TAG, "Couldn't write audio: $count")
                return false
            }
            offset += count
        }
        return true
    }

    // The main thread's

    private fun onFailed() {
        stopPlaying()
        voices = emptyList()
        listener?.onReady(emptyList())
    }

    private fun dispatch(event: Event) {
        val listener = listener ?: return
        when (event.kind) {
            Event.START -> {
                Log.d(TAG, "Playing sentence ${event.index}")
                listener.onStart(event.index)
            }
            Event.WORD -> listener.onWord(event.index, event.start, event.end)
            Event.DONE -> listener.onDone(event.index)
        }
    }

    /** A sentence starting or ending, or a word, at [frame] of what's played. */
    private class Event(val frame: Long, val index: Int, val kind: Int, val start: Int = 0, val end: Int = 0) {
        companion object {
            const val START = 0
            const val WORD = 1
            const val DONE = 2
        }
    }

    /** What one [speak] reads. Stopping it lets its threads go. */
    private inner class Playing(
        val utterances: List<SpeechEngine.Utterance>,
        val voice: String,
        val speed: Float,
        val steps: Int
    ) {
        val queue = AudioQueue(maxFrames = LOOKAHEAD_SECONDS * DEFAULT_SAMPLE_RATE, maxSentences = LOOKAHEAD_SENTENCES)
        val events = ConcurrentLinkedQueue<Event>()

        @Volatile
        var cancelled = false

        // Where what's read ends, once it's all written
        @Volatile
        var endFrame = -1L

        private var track: AudioTrack? = null

        // On the player thread: the track to play on, or null if stopped meanwhile
        fun open(sampleRate: Int): AudioTrack? {
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setSampleRate(sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
            val minimum = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
            val track = AudioTrack.Builder()
                .setAudioAttributes(audioAttributes)
                .setAudioFormat(format)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(maxOf(minimum, sampleRate / 4 * Float.SIZE_BYTES))
                .build()
            synchronized(this) {
                if (cancelled) {
                    track.release()
                    return null
                }
                this.track = track
                track.play()
            }
            return track
        }

        // Frames played so far
        fun position(): Long = synchronized(this) {
            track?.playbackHeadPosition?.toLong()?.and(0xFFFFFFFFL) ?: 0L
        }

        fun cancel() {
            cancelled = true
            queue.close()
            main.removeCallbacks(ticker)
            release()
        }

        private fun release() = synchronized(this) {
            track?.let {
                // Stops at once, and lets a blocked write return
                it.pause()
                it.flush()
                it.release()
            }
            track = null
        }

        val ticker: Runnable = object : Runnable {
            override fun run() {
                if (playing !== this@Playing) return
                val position = position()
                while (true) {
                    val event = events.peek() ?: break
                    if (event.frame > position) break
                    events.poll()
                    dispatch(event)
                    // The listener may have stopped or replaced this
                    if (playing !== this@Playing) return
                }
                val end = endFrame
                if (end >= 0 && position >= end && events.isEmpty()) {
                    playing = null
                    cancel()
                    scheduleUnload()
                    return
                }
                main.postDelayed(this, TICK_MILLIS)
            }
        }
    }

    private companion object {
        const val DEFAULT_SAMPLE_RATE = 44_100
        // The model's denoising steps. 4 sounded noticeably worse, so Standard is 5
        const val STANDARD_STEPS = 5
        const val HIGH_STEPS = 8
        const val SPEED = 1.05f
        const val LOOKAHEAD_SECONDS = 20
        const val LOOKAHEAD_SENTENCES = 3
        const val UNLOAD_AFTER_MILLIS = 60_000L
        // About 10 MB
        const val CACHE_SECONDS = 60
        const val TICK_MILLIS = 20L
        // About 50 ms at a time, so stopping is quick
        const val WRITE_FRAMES = 2048
        // Only a safeguard: each piece takes seconds at most
        const val WAKE_LOCK_TIMEOUT_MILLIS = 60_000L
    }
}
