package dev.kettu.hyangsang.playback

import dev.kettu.hyangsang.data.prefs.SpeechQuality

/**
 * Reads with [primary], and with the engine [createFallback] makes once [primary] can't read,
 * such as when its model fails to load. [SpeechEngine.Listener.onFallback] tells the listener
 * it switched, before the fallback's [SpeechEngine.Listener.onReady].
 */
class FallbackSpeechEngine(
    private val primary: SpeechEngine,
    private val createFallback: () -> SpeechEngine
) : SpeechEngine {
    private var current = primary
    private var fellBack = false

    override fun start(listener: SpeechEngine.Listener) {
        primary.start(object : SpeechEngine.Listener by listener {
            override fun onReady(voices: List<String>) {
                if (voices.isNotEmpty() || fellBack) {
                    listener.onReady(voices)
                    return
                }
                fellBack = true
                primary.shutdown()
                current = createFallback()
                listener.onFallback()
                current.start(listener)
            }
        })
    }

    override fun setVoice(name: String) = current.setVoice(name)

    override fun setRate(rate: Float) = current.setRate(rate)

    override fun setQuality(quality: SpeechQuality) = current.setQuality(quality)

    override fun speak(utterances: List<SpeechEngine.Utterance>) = current.speak(utterances)

    override fun stop() = current.stop()

    override fun shutdown() = current.shutdown()
}
