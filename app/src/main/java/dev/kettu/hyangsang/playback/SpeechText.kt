package dev.kettu.hyangsang.playback

import androidx.compose.ui.text.TextRange

/**
 * Text as it's given to the speech engine, with where each of its characters came from in the
 * text it was made from, so the words the engine reports can be shown in the original.
 */
class SpeechText internal constructor(
    val text: String,
    // The original offset of each character of text
    private val origins: IntArray,
    private val originalLength: Int
) {
    /** The range in the original text of [start] until [end] in [text]. */
    fun originalRange(start: Int, end: Int): TextRange {
        if (start >= text.length) return TextRange(originalLength)
        val from = origins[start.coerceAtLeast(0)]
        if (end <= start) return TextRange(from)
        return TextRange(from, origins[end.coerceAtMost(text.length) - 1] + 1)
    }
}

/**
 * [text] as it should be read aloud. News text has things the offline Korean voice reads badly,
 * measured by how long it takes to say them:
 *
 * - Glosses in brackets after a word, such as 주요 20개국(G20) or 국가주석(國家主席), are read as
 *   well as the word. They're left out when they're only Latin letters or Hanja.
 * - 北 is read as 배 and 露 not as 러, as news uses them. Other headline Hanja, such as 美, 中,
 *   韓, 日 and 與野, are read as news means them.
 * - The = of datelines, as in (워싱턴=연합뉴스) 이유미 특파원 =, is read as 이퀄.
 * - Symbols such as ▲ and → are read by name.
 * - Email addresses and links are spelled out.
 *
 * Symbols the voice reads well or passes over, such as ·, ~ and %, are left as they are.
 */
fun speechText(text: String): SpeechText {
    val edits = ArrayList<Edit>()
    for (match in GLOSS.findAll(text)) {
        val inside = match.groupValues[1]
        if (inside.any { it.isHangul() } || inside.none { it.isLatinLetter() || it.isHanja() }) continue
        edits += Edit(match.range.first, match.range.last + 1, "")
    }
    for (pattern in listOf(EMAIL, LINK)) {
        for (match in pattern.findAll(text)) edits += Edit(match.range.first, match.range.last + 1, " ")
    }
    for (i in text.indices) {
        val c = text[i]
        val replacement = when {
            c in HANJA_READINGS -> HANJA_READINGS.getValue(c).toString()
            c == '=' && !(text.getOrNull(i - 1)?.isDigit() == true && text.getOrNull(i + 1)?.isDigit() == true) -> " "
            c.isReadSymbol() -> " "
            else -> continue
        }
        edits += Edit(i, i + 1, replacement)
    }
    if (edits.isEmpty()) return SpeechText(text, IntArray(text.length) { it }, text.length)

    edits.sortWith(compareBy<Edit> { it.start }.thenByDescending { it.end })
    val spoken = StringBuilder(text.length)
    val origins = ArrayList<Int>(text.length)
    var at = 0
    for (edit in edits) {
        if (edit.start < at) continue // Inside one already made, such as a symbol in a link
        for (i in at until edit.start) {
            spoken.append(text[i])
            origins += i
        }
        edit.replacement.forEachIndexed { i, c ->
            spoken.append(c)
            origins += (edit.start + i).coerceAtMost(edit.end - 1)
        }
        at = edit.end
    }
    for (i in at until text.length) {
        spoken.append(text[i])
        origins += i
    }
    return SpeechText(spoken.toString(), origins.toIntArray(), text.length)
}

private class Edit(val start: Int, val end: Int, val replacement: String)

// Brackets right after a word
private val GLOSS = Regex("""(?<=\S)\(([^()]*)\)""")
private val EMAIL = Regex("""[\w.+-]+@[\w-]+(\.[\w-]+)+""")
private val LINK = Regex("""(https?://|www\.)\S+""")

private val HANJA_READINGS = mapOf('北' to '북', '露' to '러')

private fun Char.isHangul() = this in '가'..'힣' || this in '㄰'..'㆏' || this in 'ᄀ'..'ᇿ'

private fun Char.isHanja() = this in '一'..'鿿' || this in '㐀'..'䶿' || this in '豈'..'﫿'

private fun Char.isLatinLetter() = this in 'a'..'z' || this in 'A'..'Z'

// Arrows, geometric shapes and other symbols. Some the voice passes over, which is the same as
// leaving them out
private fun Char.isReadSymbol() = this in '←'..'⇿' || this in '■'..'◿' || this in '☀'..'⛿'
