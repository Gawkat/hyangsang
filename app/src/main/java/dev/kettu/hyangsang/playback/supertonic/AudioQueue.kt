package dev.kettu.hyangsang.playback.supertonic

import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * The audio made ahead of what's playing, from the thread that makes it to the one that plays
 * it. It holds up to [maxFrames] of audio or [maxSentences] sentences, whichever comes first, so
 * reading never waits on a short sentence, while little is made in vain when the listener skips.
 */
class AudioQueue(private val maxFrames: Int, private val maxSentences: Int) {
    /**
     * A piece of audio: a sentence's, or part of one, or a silence. [index] is the sentence it
     * belongs to, if any, and [words] are where its words start, in frames from its start.
     */
    class Item(
        val samples: FloatArray,
        val index: Int?,
        val startsSentence: Boolean,
        val endsSentence: Boolean,
        val words: List<WordTiming> = emptyList()
    )

    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private val items = ArrayDeque<Item>()
    private var frames = 0
    private var sentences = 0
    private var finished = false
    private var closed = false

    /** Whether there's room for more, without waiting. */
    fun hasRoom(): Boolean = lock.withLock { roomLocked() }

    private fun roomLocked() = frames < maxFrames && sentences < maxSentences

    /** Waits until there's room for more. False if the queue was closed meanwhile. */
    fun awaitRoom(): Boolean = lock.withLock {
        while (!closed && !roomLocked()) changed.await()
        !closed
    }

    /** Adds [item] even if the queue is full, as a sentence's pieces go together. False once closed. */
    fun put(item: Item): Boolean = lock.withLock {
        if (closed) return false
        items.addLast(item)
        frames += item.samples.size
        if (item.startsSentence && item.index != null) sentences++
        changed.signalAll()
        true
    }

    /** Nothing more will be put, so [take] returns null once the rest is taken. */
    fun finish() = lock.withLock {
        finished = true
        changed.signalAll()
    }

    /**
     * The next item, waiting up to [timeoutMillis] for one. Null when there's none in time, when the
     * queue is finished and empty, or once it's closed.
     */
    fun take(timeoutMillis: Long = Long.MAX_VALUE): Item? = lock.withLock {
        var left = TimeUnit.MILLISECONDS.toNanos(timeoutMillis.coerceAtMost(Long.MAX_VALUE / 1_000_000))
        while (!closed && items.isEmpty() && !finished) {
            if (left <= 0) return null
            left = changed.awaitNanos(left)
        }
        if (closed) return null
        val item = items.removeFirstOrNull() ?: return null
        frames -= item.samples.size
        if (item.startsSentence && item.index != null) sentences--
        changed.signalAll()
        item
    }

    /** Whether everything has been taken from a finished queue. */
    fun isDone(): Boolean = lock.withLock { finished && items.isEmpty() }

    /** Drops what's queued and wakes both threads, which then stop. */
    fun close() = lock.withLock {
        closed = true
        items.clear()
        frames = 0
        sentences = 0
        changed.signalAll()
    }
}
