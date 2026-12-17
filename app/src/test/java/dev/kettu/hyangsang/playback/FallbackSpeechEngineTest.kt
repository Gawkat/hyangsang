package dev.kettu.hyangsang.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FallbackSpeechEngineTest {
    private class FakeEngine(private val voices: List<String>) : SpeechEngine {
        var listener: SpeechEngine.Listener? = null
        val spoken = mutableListOf<List<SpeechEngine.Utterance>>()
        var isShutDown = false

        override fun start(listener: SpeechEngine.Listener) {
            this.listener = listener
            listener.onReady(voices)
        }

        override fun setVoice(name: String) = Unit
        override fun setRate(rate: Float) = Unit
        override fun speak(utterances: List<SpeechEngine.Utterance>) {
            spoken += utterances
        }

        override fun stop() = Unit
        override fun shutdown() {
            isShutDown = true
        }
    }

    private class Events : SpeechEngine.Listener {
        val log = mutableListOf<String>()
        override fun onReady(voices: List<String>) {
            log += "ready $voices"
        }

        override fun onFallback() {
            log += "fallback"
        }

        override fun onStart(index: Int) = Unit
        override fun onDone(index: Int) = Unit
        override fun onWord(index: Int, start: Int, end: Int) = Unit
    }

    @Test
    fun `reads with the primary engine when it can`() {
        val primary = FakeEngine(listOf("F1"))
        val events = Events()
        val engine = FallbackSpeechEngine(primary) { error("Not needed") }

        engine.start(events)
        engine.speak(listOf(SpeechEngine.Utterance.Text(0, "안녕")))

        assertEquals(listOf("ready [F1]"), events.log)
        assertEquals(1, primary.spoken.size)
    }

    @Test
    fun `falls back when the primary engine can't read`() {
        val primary = FakeEngine(emptyList())
        val fallback = FakeEngine(listOf("ko-kr-x-ism-local"))
        val events = Events()
        val engine = FallbackSpeechEngine(primary) { fallback }

        engine.start(events)
        engine.speak(listOf(SpeechEngine.Utterance.Text(0, "안녕")))

        assertEquals(listOf("fallback", "ready [ko-kr-x-ism-local]"), events.log)
        assertTrue(primary.isShutDown)
        assertEquals(1, fallback.spoken.size)
    }

    @Test
    fun `reports a fallback that can't read either`() {
        val events = Events()
        val engine = FallbackSpeechEngine(FakeEngine(emptyList())) { FakeEngine(emptyList()) }

        engine.start(events)

        assertEquals(listOf("fallback", "ready []"), events.log)
    }
}
