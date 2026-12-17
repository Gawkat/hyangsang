package dev.kettu.hyangsang.playback

import dev.kettu.hyangsang.data.prefs.SpeechQuality

/**
 * What turns sentences into speech for [SpeechPlayback]. Each sentence is spoken as one
 * [Utterance.Text], with silences between them as [Utterance.Silence].
 *
 * Only call it on the main thread. Its [Listener] is called on the main thread too, and only for
 * the utterances of the latest [speak]: never after [stop], [shutdown] or a later [speak].
 */
interface SpeechEngine {
    /** Something to say, or a silence, in the order [speak] is given them. */
    sealed interface Utterance {
        /** The sentence at [index] of what's read, as [text] to say. */
        data class Text(val index: Int, val text: String) : Utterance

        /** A silence of [millis], which stands for the sentence at [index] if it has one. */
        data class Silence(val millis: Long, val index: Int? = null) : Utterance
    }

    interface Listener {
        /**
         * The engine has started, with the [voices] it can read with, or none if it can't read.
         * Called again after [onFallback], for the engine read with instead.
         */
        fun onReady(voices: List<String>)

        /**
         * The engine couldn't read, and another reads instead. What was queued is forgotten, and
         * [onReady] follows once the other engine is ready.
         */
        fun onFallback() {}

        /** The utterance for the sentence at [index] started. */
        fun onStart(index: Int)

        /** The utterance for the sentence at [index] finished, or failed. */
        fun onDone(index: Int)

        /** The word from [start] to [end] in the text of the sentence at [index] is being spoken. */
        fun onWord(index: Int, start: Int, end: Int)
    }

    /** Starts the engine, which calls [Listener.onReady] once it's ready or has failed. */
    fun start(listener: Listener)

    /** Reads with the voice named [name], one of those given to [Listener.onReady]. */
    fun setVoice(name: String)

    /** Sets how fast to read, as a multiple of the normal rate, for the utterances queued next. */
    fun setRate(rate: Float)

    /**
     * Sets how carefully to make speech, for the utterances queued next. Only engines that make
     * their own speech, such as Supertonic, have levels to choose from.
     */
    fun setQuality(quality: SpeechQuality) {}

    /** Replaces what's being spoken with [utterances], spoken one after the other. */
    fun speak(utterances: List<Utterance>)

    /** Stops speaking and forgets what was queued. */
    fun stop()

    /** Stops speaking and lets the engine go. It can't be started again. */
    fun shutdown()
}
