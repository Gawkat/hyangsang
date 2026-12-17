package dev.kettu.hyangsang.playback.supertonic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class AudioQueueTest {
    private fun sentence(index: Int, frames: Int = 10, starts: Boolean = true, ends: Boolean = true) =
        AudioQueue.Item(FloatArray(frames), index, starts, ends)

    @Test
    fun `it holds up to the sentence limit`() {
        val queue = AudioQueue(maxFrames = 1000, maxSentences = 2)
        queue.put(sentence(0))
        assertTrue(queue.hasRoom())
        queue.put(sentence(1))
        assertFalse(queue.hasRoom())

        queue.take()
        assertTrue(queue.hasRoom())
    }

    @Test
    fun `it holds up to the frame limit`() {
        val queue = AudioQueue(maxFrames = 100, maxSentences = 10)
        queue.put(sentence(0, frames = 60))
        assertTrue(queue.hasRoom())
        queue.put(sentence(1, frames = 60))
        assertFalse(queue.hasRoom())
    }

    @Test
    fun `a sentence's later pieces and plain silences don't count as sentences`() {
        val queue = AudioQueue(maxFrames = 1000, maxSentences = 1)
        queue.put(AudioQueue.Item(FloatArray(10), null, startsSentence = false, endsSentence = false))
        assertTrue(queue.hasRoom())
        queue.put(sentence(0, ends = false))
        assertFalse(queue.hasRoom())
        queue.take()
        queue.take()
        queue.put(sentence(0, starts = false))
        assertTrue(queue.hasRoom())
    }

    @Test
    fun `items come out in order, then nothing once finished`() {
        val queue = AudioQueue(maxFrames = 1000, maxSentences = 10)
        val first = sentence(0)
        val second = sentence(1)
        queue.put(first)
        queue.put(second)
        queue.finish()

        assertSame(first, queue.take())
        assertFalse(queue.isDone())
        assertSame(second, queue.take())
        assertTrue(queue.isDone())
        assertNull(queue.take())
    }

    @Test
    fun `take gives up after its timeout`() {
        assertNull(AudioQueue(maxFrames = 1000, maxSentences = 10).take(timeoutMillis = 10))
    }

    @Test
    fun `closing drops what's queued and wakes a waiting producer`() {
        val queue = AudioQueue(maxFrames = 1000, maxSentences = 1)
        queue.put(sentence(0))
        val waited = CountDownLatch(1)
        var hadRoom = true
        thread {
            hadRoom = queue.awaitRoom()
            waited.countDown()
        }

        queue.close()
        assertTrue(waited.await(5, TimeUnit.SECONDS))
        assertFalse(hadRoom)
        assertNull(queue.take())
        assertFalse(queue.put(sentence(1)))
    }

    @Test
    fun `taking makes room for a waiting producer`() {
        val queue = AudioQueue(maxFrames = 1000, maxSentences = 1)
        queue.put(sentence(0))
        val waited = CountDownLatch(1)
        thread {
            if (queue.awaitRoom()) waited.countDown()
        }

        assertFalse(waited.await(50, TimeUnit.MILLISECONDS))
        assertEquals(0, queue.take()?.index)
        assertTrue(waited.await(5, TimeUnit.SECONDS))
    }
}
