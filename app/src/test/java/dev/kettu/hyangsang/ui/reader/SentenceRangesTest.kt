package dev.kettu.hyangsang.ui.reader

import dev.kettu.hyangsang.parser.ContentBlock
import dev.kettu.hyangsang.playback.HEADING_BLOCK
import dev.kettu.hyangsang.playback.spokenSentences
import org.junit.Assert.assertEquals
import org.junit.Test

class SentenceRangesTest {

    private fun sentences(text: String): List<String> =
        sentenceRanges(text).map { text.substring(it.start, it.end) }

    @Test
    fun `splits a paragraph into trimmed sentences`() {
        assertEquals(
            listOf("첫 문장이다.", "두 번째인가?", "마지막이다!"),
            sentences("  첫 문장이다. 두 번째인가?  마지막이다! ")
        )
    }

    @Test
    fun `keeps decimals, ellipses inside words and runs of terminators whole`() {
        assertEquals(
            listOf("성장률은 3.5%로 떨어졌다.", "포프모빌…콘서트장으로 갔다?!", "끝"),
            sentences("성장률은 3.5%로 떨어졌다. 포프모빌…콘서트장으로 갔다?! 끝")
        )
    }

    @Test
    fun `keeps closing quotes with their sentence`() {
        assertEquals(
            listOf("그는 \"괜찮다.\"라고 말했다.", "\"정말이다.\"", "다음 문장."),
            sentences("그는 \"괜찮다.\"라고 말했다. \"정말이다.\" 다음 문장.")
        )
    }

    @Test
    fun `splits at line breaks and drops punctuation-only pieces`() {
        assertEquals(listOf("제목", "본문이다."), sentences("제목\n...\n본문이다."))
    }

    @Test
    fun `speaks paragraphs and headings only`() {
        val blocks = listOf(
            ContentBlock.Heading("제목", level = 2),
            ContentBlock.Dateline("2026년 12월 13일"),
            ContentBlock.Text("하나. 둘."),
            ContentBlock.Footer("저작권자")
        )
        val sentences = spokenSentences(blocks)
        assertEquals(listOf(0, 2, 2), sentences.map { it.blockIndex })
        assertEquals(listOf("제목", "하나.", "둘."), sentences.map { it.text })
    }

    @Test
    fun `speaks the heading before the blocks`() {
        val sentences = spokenSentences(listOf(ContentBlock.Text("본문이다.")), heading = "첫째 장")
        assertEquals(listOf(HEADING_BLOCK, 0), sentences.map { it.blockIndex })
        assertEquals(listOf("첫째 장", "본문이다."), sentences.map { it.text })
        assertEquals(sentences, spokenSentences(listOf(ContentBlock.Text("본문이다.")), heading = " ").let {
            listOf(sentences[0]) + it
        })
    }
}
