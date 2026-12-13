package dev.kettu.hyangsang.data.prefs

enum class ReaderFont { SANS, SERIF }

enum class ReaderFontWeight { REGULAR, MEDIUM, BOLD }

// Horizontal padding around the article text, in dp
enum class ReaderMargin(val dp: Int) { NARROW(12), NORMAL(16), WIDE(28) }

// How a book's paragraphs are set apart: indented as in print, or with space between them as
// articles are
enum class BookParagraphs { INDENTED, SPACED }

data class ReaderSettings(
    val textSize: Int = DEFAULT_TEXT_SIZE, // sp
    val font: ReaderFont = ReaderFont.SANS,
    val fontWeight: ReaderFontWeight = ReaderFontWeight.REGULAR,
    val lineSpacing: Float = DEFAULT_LINE_SPACING, // multiple of the text size
    val margin: ReaderMargin = ReaderMargin.NORMAL,
    val bookParagraphs: BookParagraphs = BookParagraphs.INDENTED,
    // How fast text is read aloud, as a multiple of the speech engine's normal rate
    val speechRate: Float = DEFAULT_SPEECH_RATE,
    // The name of the voice to read aloud with, or null for the default
    val speechVoice: String? = null
) {
    companion object {
        const val DEFAULT_TEXT_SIZE = 20
        const val MIN_TEXT_SIZE = 14
        const val MAX_TEXT_SIZE = 30
        const val DEFAULT_LINE_SPACING = 1.6f
        const val MIN_LINE_SPACING = 1.2f
        const val MAX_LINE_SPACING = 2.2f
        const val DEFAULT_SPEECH_RATE = 1f

        // Mostly slower than normal, which is fast for a learner
        val SPEECH_RATES = listOf(0.6f, 0.7f, 0.8f, 0.9f, 1f, 1.2f, 1.5f)
    }
}
