package dev.kettu.hyangsang.ui.reader

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.em
import dev.kettu.hyangsang.parser.ContentBlock
import dev.kettu.hyangsang.parser.ContentSpan
import dev.kettu.hyangsang.parser.SpanType

/**
 * The word the user tapped. [textId] identifies which text on the screen it belongs to, so that
 * only the tapped occurrence is highlighted (not every identical word in the article), and only
 * the affected paragraph has to recompose when the selection changes.
 */
@Immutable
data class WordSelection(
    val textId: String,
    val range: TextRange,
    val token: String,
    // Window y of the bottom of the tapped line, used to keep the word visible above the lookup sheet
    val anchorY: Float? = null,
    // The sentence around the word, which helps rank dictionary entries
    val sentence: String = ""
)

/** The selected range if the selection belongs to the text with [textId], otherwise null. */
fun WordSelection?.rangeIn(textId: String): TextRange? =
    if (this != null && this.textId == textId) range else null

// Punctuation that separates words even without a space around it, as in 포프모빌…콘서트장,
// 한·미, 10∼20일 or 주(9월. Periods and commas are not here, so 3.5 and 1,000 stay whole.
private const val WORD_SEPARATORS = "…⋯·ㆍ‧/~∼～–—―=()[]{}<>「」『』《》〈〉【】\"'“”‘’▲△▶▷◆◇■□●○"

private fun Char.separatesWords() = isWhitespace() || this in WORD_SEPARATORS

internal const val LOOKUP_TRIM_CHARS = "!.?,"

// Context beyond this many characters on either side of a word adds little to a lookup
private const val MAX_SENTENCE_CONTEXT = 200

/** The sentence in [text] containing the word from [start] to [end], trimmed. */
internal fun sentenceAround(text: String, start: Int, end: Int): String {
    var sentenceStart = start
    val minStart = (start - MAX_SENTENCE_CONTEXT).coerceAtLeast(0)
    while (sentenceStart > minStart && !isSentenceEnd(text, sentenceStart - 1)) sentenceStart--

    // The word itself may end the sentence, as in 했다.
    var sentenceEnd = (start until end).firstOrNull { isSentenceEnd(text, it) } ?: end
    if (sentenceEnd == end) {
        val maxEnd = (end + MAX_SENTENCE_CONTEXT).coerceAtMost(text.length)
        while (sentenceEnd < maxEnd && !isSentenceEnd(text, sentenceEnd)) sentenceEnd++
    }
    if (sentenceEnd < text.length && isSentenceEnd(text, sentenceEnd)) sentenceEnd++ // Keep the terminator

    return text.substring(sentenceStart, sentenceEnd).trim()
}

// Closing quotes and brackets that belong to the sentence they follow, as in "했다."
private const val SENTENCE_CLOSERS = "\"'”’)」』》〉】"

/**
 * The sentences of [text], trimmed, for reading aloud one at a time. A sentence ends at a
 * terminator followed by a space or the end of the text, so 3.5 and 포프모빌…콘서트장 stay
 * whole. Runs of terminators, as in ?! or ..., and closing quotes stay with their sentence.
 */
internal fun sentenceRanges(text: String): List<TextRange> {
    val ranges = ArrayList<TextRange>()
    fun add(start: Int, end: Int) {
        var s = start
        var e = end
        while (s < e && text[s].isWhitespace()) s++
        while (e > s && text[e - 1].isWhitespace()) e--
        // Nothing to say in a sentence of only punctuation
        if ((s until e).any { text[it].isLetterOrDigit() }) ranges += TextRange(s, e)
    }

    var start = 0
    var i = 0
    while (i < text.length) {
        if (!isSentenceEnd(text, i)) {
            i++
            continue
        }
        var end = i + 1
        while (text[i] != '\n' && end < text.length && (text[end] in SENTENCE_CLOSERS || text[end] in "!?.…。")) end++
        if (text[i] == '\n' || end == text.length || text[end].isWhitespace()) {
            add(start, end)
            start = end
        }
        i = end
    }
    add(start, text.length)
    return ranges
}

// A period only ends a sentence before a space, closing quote or the end, so 3.5 doesn't
private fun isSentenceEnd(text: String, index: Int): Boolean = when (text[index]) {
    '\n', '!', '?', '。', '…' -> true
    '.' -> index + 1 == text.length || text[index + 1].isWhitespace() || text[index + 1] in "\"'”’)"
    else -> false
}

/** The sentence being read aloud in a text, and the word in it if the engine reports words. */
@Immutable
data class SpokenRanges(val sentence: TextRange, val word: TextRange? = null)

/**
 * Korean line breaking: by default Android may break a line between any two Hangul syllables.
 * Phrase-based word breaking (Android 13+) keeps Korean words intact and breaks at spaces,
 * like the previous one-composable-per-word layout did. On older versions this is ignored.
 */
internal val KoreanLineBreak = LineBreak(
    strategy = LineBreak.Strategy.HighQuality,
    strictness = LineBreak.Strictness.Normal,
    wordBreak = LineBreak.WordBreak.Phrase
)
internal val KoreanLocale = LocaleList("ko-KR")

/** Start/end offsets of every word, for binary searching tap positions. */
@Immutable
internal class WordRanges(val starts: IntArray, val ends: IntArray) {
    /** Index of the word containing [offset] (end-inclusive, so taps on the last glyph count). */
    fun indexAt(offset: Int): Int {
        var lo = 0
        var hi = starts.size - 1
        var candidate = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (starts[mid] <= offset) {
                candidate = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return if (candidate >= 0 && offset <= ends[candidate]) candidate else -1
    }

    companion object {
        fun of(text: String): WordRanges {
            val starts = ArrayList<Int>()
            val ends = ArrayList<Int>()
            var i = 0
            while (i < text.length) {
                if (text[i].separatesWords()) {
                    i++
                    continue
                }
                starts += i
                while (i < text.length && !text[i].separatesWords()) i++
                ends += i
            }
            return WordRanges(starts.toIntArray(), ends.toIntArray())
        }
    }
}

/**
 * Renders [text] as a single [Text] where every word is tappable.
 *
 * Here the whole paragraph is laid out once, and a single tap handler maps the
 * tap position to a character offset and from there to the word. [onLongPress] gets the
 * offset of a long press.
 */
@Composable
fun ClickableText(
    text: String,
    textId: String,
    selectedRange: TextRange?,
    onWordClick: (selection: WordSelection, lookupWord: String) -> Unit,
    style: TextStyle,
    modifier: Modifier = Modifier,
    spans: List<ContentSpan> = emptyList(),
    onNoteClick: ((String) -> Unit)? = null,
    spoken: SpokenRanges? = null,
    onLongPress: ((offset: Int) -> Unit)? = null,
) {
    val wordRanges = remember(text) { WordRanges.of(text) }
    val highlight = SpanStyle(
        background = MaterialTheme.colorScheme.tertiaryContainer,
        color = MaterialTheme.colorScheme.onTertiaryContainer
    )

    val noteStyle = SpanStyle(
        color = MaterialTheme.colorScheme.primary,
        fontSize = 0.75.em,
        baselineShift = BaselineShift.Superscript
    )
    val spokenSentenceStyle = SpanStyle(background = MaterialTheme.colorScheme.secondaryContainer)
    val spokenWordStyle = SpanStyle(textDecoration = TextDecoration.Underline)
    val annotatedText = remember(
        text, spans, selectedRange, highlight, noteStyle, spoken, spokenSentenceStyle
    ) {
        buildWordText(
            text, spans, selectedRange, highlight, noteStyle,
            spoken, spokenSentenceStyle, spokenWordStyle
        )
    }

    // Only read from the tap handler, never during composition, so updating it does not
    // trigger recomposition.
    var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    // A plain holder: onPlaced runs on every scroll frame, and a snapshot write there is wasted work
    val coordinates = remember { CoordinatesHolder() }
    val currentOnWordClick by rememberUpdatedState(onWordClick)
    val currentOnNoteClick by rememberUpdatedState(onNoteClick)
    val currentTextId by rememberUpdatedState(textId)
    val currentOnLongPress by rememberUpdatedState(onLongPress)
    val haptics = LocalHapticFeedback.current

    // The offset of the character at position, or null beside or below the text, where
    // getOffsetForPosition would otherwise snap to the nearest character
    fun offsetAt(layout: TextLayoutResult, position: Offset): Int? {
        if (position.y < 0f || position.y > layout.size.height) return null
        val line = layout.getLineForVerticalPosition(position.y)
        if (position.x < layout.getLineLeft(line) || position.x > layout.getLineRight(line)) return null
        return layout.getOffsetForPosition(position)
    }

    Text(
        text = annotatedText,
        style = style.merge(TextStyle(lineBreak = KoreanLineBreak, localeList = KoreanLocale)),
        onTextLayout = { textLayout = it },
        modifier = modifier
            .onPlaced { coordinates.value = it }
            .pointerInput(text, spans, onLongPress != null) {
                detectTapGestures(
                    onLongPress = if (onLongPress == null) null else { position ->
                        val layout = textLayout
                        val offset = layout?.let { offsetAt(it, position) }
                        if (offset != null) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            currentOnLongPress?.invoke(offset)
                        }
                    }
                ) { position ->
                    val layout = textLayout ?: return@detectTapGestures
                    val offset = offsetAt(layout, position) ?: return@detectTapGestures
                    val line = layout.getLineForVerticalPosition(position.y)
                    // A footnote marker shows its note rather than looking up the number
                    val note = spans.firstOrNull { it.type == SpanType.NOTE && offset in it.start until it.end }?.note
                    val onNote = currentOnNoteClick
                    if (note != null && onNote != null) {
                        onNote(note)
                        return@detectTapGestures
                    }

                    val index = wordRanges.indexAt(offset)
                    if (index < 0) return@detectTapGestures

                    val start = wordRanges.starts[index]
                    val end = wordRanges.ends[index]
                    val token = text.substring(start, end)
                    val anchorY = coordinates.value
                        ?.takeIf { it.isAttached }
                        ?.localToWindow(Offset(0f, layout.getLineBottom(line)))
                        ?.y
                    currentOnWordClick(
                        WordSelection(
                            textId = currentTextId,
                            range = TextRange(start, end),
                            token = token,
                            anchorY = anchorY,
                            sentence = sentenceAround(text, start, end)
                        ),
                        token.trim { it in LOOKUP_TRIM_CHARS }
                    )
                }
            }
    )
}

private fun buildWordText(
    text: String,
    spans: List<ContentSpan>,
    selectedRange: TextRange?,
    highlight: SpanStyle,
    noteStyle: SpanStyle,
    spoken: SpokenRanges?,
    spokenSentenceStyle: SpanStyle,
    spokenWordStyle: SpanStyle
): AnnotatedString = AnnotatedString.Builder(text).apply {
    // Under the selection, so a word looked up while listening shows as selected
    if (spoken != null) {
        val sentence = spoken.sentence
        if (sentence.end <= text.length) addStyle(spokenSentenceStyle, sentence.start, sentence.end)
        val word = spoken.word
        if (word != null && word.end <= text.length) addStyle(spokenWordStyle, word.start, word.end)
    }
    for (span in spans) {
        val start = span.start.coerceIn(0, text.length)
        val end = span.end.coerceIn(start, text.length)
        if (start == end) continue
        val spanStyle = when (span.type) {
            SpanType.BOLD -> SpanStyle(fontWeight = FontWeight.Bold)
            SpanType.ITALIC -> SpanStyle(fontStyle = FontStyle.Italic)
            SpanType.NOTE -> noteStyle
        }
        addStyle(spanStyle, start, end)
    }
    if (selectedRange != null && selectedRange.end <= text.length) {
        addStyle(highlight, selectedRange.start, selectedRange.end)
    }
}.toAnnotatedString()

private class CoordinatesHolder {
    var value: LayoutCoordinates? = null
}

@Composable
fun ParagraphContent(
    textBlock: ContentBlock.Text,
    textId: String,
    selectedRange: TextRange?,
    style: TextStyle,
    onWordClick: (WordSelection, String) -> Unit,
    onNoteClick: ((String) -> Unit)? = null,
    spoken: SpokenRanges? = null,
    onLongPress: ((offset: Int) -> Unit)? = null
) {
    ClickableText(
        text = textBlock.text,
        textId = textId,
        spans = textBlock.spans,
        selectedRange = selectedRange,
        onWordClick = onWordClick,
        style = style,
        onNoteClick = onNoteClick,
        spoken = spoken,
        onLongPress = onLongPress,
        modifier = Modifier.fillMaxWidth()
    )
}
