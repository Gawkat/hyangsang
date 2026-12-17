package dev.kettu.hyangsang.playback.supertonic

import kotlin.math.abs
import kotlin.math.sqrt

/** Where a word, from [start] until [end] in the text read, is heard: [frame] is the sample it starts at. */
data class WordTiming(val start: Int, val end: Int, val frame: Int)

/**
 * Supertonic pads what it reads with about half a second of silence at both ends, and reports no
 * timing for words. These work both out from the audio itself.
 */
object SupertonicAudio {
    private const val FRAME_MS = 10

    // Loudness per 10 ms frame
    private fun frameRms(samples: FloatArray, sampleRate: Int): FloatArray {
        val size = sampleRate * FRAME_MS / 1000
        return FloatArray((samples.size + size - 1) / size) { f ->
            var sum = 0.0
            val from = f * size
            val to = minOf(samples.size, from + size)
            for (i in from until to) sum += samples[i] * samples[i]
            sqrt(sum / (to - from).coerceAtLeast(1)).toFloat()
        }
    }

    private fun voiced(rms: FloatArray): BooleanArray {
        val threshold = maxOf(0.004f, (rms.maxOrNull() ?: 0f) * 0.06f)
        return BooleanArray(rms.size) { rms[it] > threshold }
    }

    /**
     * [samples] with the silence at both ends cut to [leadMs] and [trailMs], which together are
     * the pause between one piece and the next.
     */
    fun trim(samples: FloatArray, sampleRate: Int, leadMs: Int = 80, trailMs: Int = 150): FloatArray {
        val voiced = voiced(frameRms(samples, sampleRate))
        val first = voiced.indexOfFirst { it }
        val last = voiced.indexOfLast { it }
        if (first < 0) return samples
        val frame = sampleRate * FRAME_MS / 1000
        val from = maxOf(0, first * frame - leadMs * sampleRate / 1000)
        val to = minOf(samples.size, (last + 1) * frame + trailMs * sampleRate / 1000)
        return samples.copyOfRange(from, to)
    }

    /**
     * When each word of [text] starts in [samples], for the words in [range] of it. Time is spread
     * over the words by how long they take to say, roughly a syllable per Hangul character, and
     * pauses in the audio are lined up with the punctuation nearest to where they fall.
     */
    fun words(text: String, samples: FloatArray, sampleRate: Int, range: IntRange = text.indices): List<WordTiming> {
        val words = WORD.findAll(text.substring(range.first, range.last + 1))
            .map { (it.range.first + range.first)..(it.range.last + range.first) }
            .toList()
        if (words.isEmpty()) return emptyList()
        val rms = frameRms(samples, sampleRate)
        val voiced = voiced(rms)
        var first = voiced.indexOfFirst { it }
        var last = voiced.indexOfLast { it }
        if (first < 0) return words.map { WordTiming(it.first, it.last + 1, 0) }
        val frame = sampleRate * FRAME_MS / 1000

        // Silent stretches inside the speech, joined across sounds of under 60 ms, as frame ranges
        val silences = ArrayList<IntArray>()
        var silentFrom = -1
        for (f in first..last) {
            if (!voiced[f]) {
                if (silentFrom < 0) silentFrom = f
            } else if (silentFrom >= 0) {
                val previous = silences.lastOrNull()
                if (previous != null && silentFrom - previous[1] < 6) previous[1] = f else silences += intArrayOf(silentFrom, f)
                silentFrom = -1
            }
        }
        // Pauses are 120 ms or more. A short sound before the first or after the last is breath.
        val pauses = silences.filter { it[1] - it[0] >= 12 }.toMutableList()
        if (pauses.isNotEmpty() && last + 1 - pauses.last()[1] < 25) last = pauses.removeAt(pauses.lastIndex)[0] - 1
        if (pauses.isNotEmpty() && pauses.first()[0] - first < 25) first = pauses.removeAt(0)[1]

        // Cumulative weight at the start of each word, and in total
        val weights = words.mapIndexed { i, word ->
            weight(text.substring(word.first, word.last + 1)) + if (i < words.lastIndex) GAP else 0f
        }
        val starts = weights.runningFold(0f) { a, b -> a + b }
        val total = starts.last()
        val breaks = words.indices.filter { i -> i < words.lastIndex && text[words[i].last] in BREAKS }.toSet()

        // Anchors from weight to frame: the ends of the speech, then pauses at word boundaries,
        // longest first, each placed between the anchors already around it. Punctuation takes a
        // pause from further away than a plain space does.
        class Anchor(val weight: Float, val left: Int, val right: Int)
        val anchors = mutableListOf(Anchor(0f, first, first), Anchor(total, last + 1, last + 1))
        for (pause in pauses.sortedByDescending { it[1] - it[0] }) {
            val lower = anchors.filter { it.right <= pause[0] }.maxByOrNull { it.right } ?: continue
            val upper = anchors.filter { it.left >= pause[1] }.minByOrNull { it.left } ?: continue
            val span = upper.weight - lower.weight
            val expected = lower.weight + (pause[0] - lower.right).toFloat() / (upper.left - lower.right).coerceAtLeast(1) * span
            val candidates = (1..words.lastIndex).filter { starts[it] > lower.weight && starts[it] < upper.weight }
            fun nearest(among: List<Int>, tolerance: Float) =
                among.minByOrNull { abs(starts[it] - expected) }?.takeIf { abs(starts[it] - expected) < span * tolerance }
            val chosen = nearest(candidates.filter { it - 1 in breaks }, 0.25f)
                ?: (if (pause[1] - pause[0] >= 20) nearest(candidates, 0.1f) else null)
                ?: continue
            anchors += Anchor(starts[chosen], pause[0], pause[1])
            anchors.sortBy { it.weight }
        }

        return words.mapIndexed { i, word ->
            val w = starts[i]
            val at = anchors.indexOfLast { it.weight <= w }
            val a = anchors[at]
            val f = if (a.weight == w || at == anchors.lastIndex) {
                a.right
            } else {
                val b = anchors[at + 1]
                a.right + ((w - a.weight) / (b.weight - a.weight) * (b.left - a.right)).toInt()
            }
            WordTiming(word.first, word.last + 1, f * frame)
        }
    }

    // About how many syllables a word takes to say
    private fun weight(word: String): Float {
        var w = 0f
        for ((i, c) in word.withIndex()) {
            w += when {
                c in 'a'..'z' && word.take(i).any { it.isDigit() } -> 1.5f
                c in '가'..'힣' -> 1f
                c.isDigit() -> 1.3f
                c in 'A'..'Z' -> 1.5f
                c.isLetter() -> 0.5f
                c == '%' -> 3f
                else -> 0f
            }
        }
        return w.coerceAtLeast(0.5f)
    }

    private val WORD = Regex("\\S+")
    private const val GAP = 0.3f
    private const val BREAKS = ",.!?;:\"'”’)」』…"
}
