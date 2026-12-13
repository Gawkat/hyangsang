package dev.kettu.hyangsang.playback

import androidx.compose.ui.text.TextRange
import org.junit.Assert.assertEquals
import org.junit.Test

class SentenceIndexAtTest {

    // Block 0: "첫 문장. 둘째 문장." Block 2: "셋째 문장." Block 1 is an image, which isn't read
    private val sentences = listOf(
        SpokenSentence(HEADING_BLOCK, TextRange(0, 3), "제목"),
        SpokenSentence(0, TextRange(0, 5), "첫 문장."),
        SpokenSentence(0, TextRange(6, 12), "둘째 문장."),
        SpokenSentence(2, TextRange(0, 6), "셋째 문장.")
    )

    @Test
    fun `finds the sentence at the offset`() {
        assertEquals(1, sentenceIndexAt(sentences, blockIndex = 0, offset = 2))
        assertEquals(2, sentenceIndexAt(sentences, blockIndex = 0, offset = 8))
        assertEquals(3, sentenceIndexAt(sentences, blockIndex = 2, offset = 0))
    }

    @Test
    fun `reads the heading`() {
        assertEquals(0, sentenceIndexAt(sentences, blockIndex = HEADING_BLOCK, offset = 1))
    }

    @Test
    fun `takes the sentence before a space between sentences`() {
        assertEquals(1, sentenceIndexAt(sentences, blockIndex = 0, offset = 5))
    }

    @Test
    fun `takes the last sentence past the end of the block`() {
        assertEquals(2, sentenceIndexAt(sentences, blockIndex = 0, offset = 40))
    }

    @Test
    fun `finds nothing in a block that isn't read`() {
        assertEquals(-1, sentenceIndexAt(sentences, blockIndex = 1, offset = 0))
        assertEquals(-1, sentenceIndexAt(emptyList(), blockIndex = 0, offset = 0))
    }
}
