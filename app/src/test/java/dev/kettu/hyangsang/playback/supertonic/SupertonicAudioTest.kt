package dev.kettu.hyangsang.playback.supertonic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

class SupertonicAudioTest {
    private val rate = 16_000

    // Audio of silences and sounds, each given in milliseconds
    private fun audio(vararg parts: Pair<Boolean, Int>): FloatArray {
        val samples = ArrayList<Float>()
        for ((sound, millis) in parts) {
            repeat(millis * rate / 1000) { i ->
                samples += if (sound) (0.3 * sin(2 * Math.PI * 220 * i / rate)).toFloat() else 0f
            }
        }
        return samples.toFloatArray()
    }

    private fun silence(millis: Int) = false to millis
    private fun sound(millis: Int) = true to millis

    private fun assertNear(expected: Int, actual: Int, tolerance: Int) =
        assertTrue("expected about $expected, was $actual", abs(expected - actual) <= tolerance)

    @Test
    fun `trim cuts the silence at both ends to the lead and trail`() {
        val trimmed = SupertonicAudio.trim(audio(silence(500), sound(1000), silence(500)), rate)

        assertNear((80 + 1000 + 150) * rate / 1000, trimmed.size, 10 * rate / 1000)
    }

    @Test
    fun `trim leaves silence alone`() {
        val samples = audio(silence(300))

        assertSame(samples, SupertonicAudio.trim(samples, rate))
    }

    @Test
    fun `words start where the speech does and after a pause at a comma`() {
        val text = "하나, 둘셋넷"
        val samples = audio(silence(100), sound(400), silence(300), sound(600), silence(100))
        val words = SupertonicAudio.words(text, samples, rate)

        assertEquals(listOf(0 to 3, 4 to 7), words.map { it.start to it.end })
        assertNear(100 * rate / 1000, words[0].frame, 10 * rate / 1000)
        assertNear(800 * rate / 1000, words[1].frame, 10 * rate / 1000)
    }

    @Test
    fun `words without pauses are spread by syllables`() {
        val text = "하나 둘셋넷다섯여섯"
        val samples = audio(sound(1000))
        val words = SupertonicAudio.words(text, samples, rate)

        // 2 syllables and a gap of 0.3 out of 9.3
        assertNear((1000 * 2.3 / 9.3 * rate / 1000).toInt(), words[1].frame, 10 * rate / 1000)
    }

    @Test
    fun `words of a piece are placed in the whole text`() {
        val text = "앞의 말, 뒤의 말"
        val words = SupertonicAudio.words(text, audio(sound(500)), rate, 6..9)

        assertEquals(listOf(6 to 8, 9 to 10), words.map { it.start to it.end })
        assertEquals(0, words[0].frame)
    }
}
