package dev.kettu.hyangsang.playback.supertonic

import java.text.Normalizer

/** Preparing text for Supertonic, adapted from Supertonic's Java example (see [Supertonic]). */
object SupertonicText {
    /**
     * Sentences longer than this are read in pieces split at commas. Supertonic only starts playing
     * a piece once it's made, which takes about a third of its playing time, so shorter pieces
     * start sooner.
     */
    const val PIECE_CHARS = 80

    // The longest Korean text the model reads well in one go
    private const val MAX_CHARS = 120

    // A part this short, such as 한편, at the start, is read with what's next to it
    private const val SHORT_CHARS = 20

    private val REPLACEMENTS = listOf(
        "–" to "-", "‑" to "-", "—" to "-", "_" to " ",
        "“" to "\"", "”" to "\"", "‘" to "'", "’" to "'",
        "´" to "'", "`" to "'", "[" to " ", "]" to " ", "|" to " ", "/" to " ", "#" to " ",
        "→" to " ", "←" to " ", "@" to " at "
    )
    private val EMOJI = Regex("[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}]")
    private val SYMBOLS = Regex("[♥☆♡©\\\\]")
    private val SPACE_BEFORE_PUNCTUATION = Regex(" ([,.!?;:'])")
    private val SPACES = Regex("\\s+")
    private val ENDS_WITH_PUNCTUATION = Regex(".*[.!?;:,'\"“”‘’)\\]}…。」』】〉》›»]$")

    /**
     * [text] as the model reads it: Hangul decomposed into its letters, symbols it can't read left
     * out, with an end mark, in the Korean language tags.
     */
    fun prepare(text: String): String {
        var s = Normalizer.normalize(text, Normalizer.Form.NFKD)
        s = EMOJI.replace(s, "")
        for ((from, to) in REPLACEMENTS) s = s.replace(from, to)
        s = SYMBOLS.replace(s, "")
        s = SPACE_BEFORE_PUNCTUATION.replace(s, "$1")
        while ("\"\"" in s) s = s.replace("\"\"", "\"")
        while ("''" in s) s = s.replace("''", "'")
        s = SPACES.replace(s, " ").trim()
        if (!ENDS_WITH_PUNCTUATION.matches(s)) s += "."
        return "<ko>$s</ko>"
    }

    /**
     * The pieces to read [text] in, as ranges of it without the spaces around them. A sentence of
     * up to [PIECE_CHARS] is one piece. A longer one is split after commas, joining parts while they
     * fit, and a short part to its neighbour unless the two are much longer than [MAX_CHARS]. A part with no
     * comma in [MAX_CHARS] is split between words.
     */
    fun pieces(text: String): List<IntRange> {
        val whole = trimmed(text, 0, text.length) ?: return emptyList()
        if (whole.last - whole.first + 1 <= PIECE_CHARS) return listOf(whole)

        val parts = ArrayList<IntRange>()
        var from = whole.first
        for (i in whole) {
            if (text[i] == ',' || text[i] == '，' || i == whole.last) {
                trimmed(text, from, i + 1)?.let { parts += splitLong(text, it) }
                from = i + 1
            }
        }

        val pieces = ArrayList<IntRange>()
        for (part in parts) {
            val last = pieces.lastOrNull()
            val joined = if (last == null) 0 else part.last - last.first + 1
            val short = last != null && (length(last) < SHORT_CHARS || length(part) < SHORT_CHARS)
            if (last != null && (joined <= PIECE_CHARS || short && joined <= MAX_CHARS + SHORT_CHARS)) {
                pieces[pieces.lastIndex] = last.first..part.last
            } else {
                pieces += part
            }
        }
        return pieces
    }

    private fun length(range: IntRange) = range.last - range.first + 1

    // A part over MAX_CHARS, split between words into pieces of up to PIECE_CHARS
    private fun splitLong(text: String, part: IntRange): List<IntRange> {
        if (part.last - part.first + 1 <= MAX_CHARS) return listOf(part)
        val pieces = ArrayList<IntRange>()
        var start = part.first
        var lastSpace = -1
        for (i in part) {
            if (text[i].isWhitespace()) lastSpace = i
            if (i - start + 1 > PIECE_CHARS && lastSpace > start) {
                trimmed(text, start, lastSpace)?.let { pieces += it }
                start = lastSpace + 1
                lastSpace = -1
            }
        }
        trimmed(text, start, part.last + 1)?.let { pieces += it }
        return pieces
    }

    // The range from start until end without the spaces at either end, or null if it's all space
    private fun trimmed(text: String, start: Int, end: Int): IntRange? {
        var from = start
        var to = end
        while (from < to && text[from].isWhitespace()) from++
        while (to > from && text[to - 1].isWhitespace()) to--
        return if (from < to) from until to else null
    }
}
