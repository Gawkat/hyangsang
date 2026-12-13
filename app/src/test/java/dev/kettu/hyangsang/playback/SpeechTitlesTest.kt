package dev.kettu.hyangsang.playback

import androidx.compose.ui.text.TextRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTitlesTest {

    private fun phrases(text: String, maxChars: Int = 16): List<String> =
        titlePhrases(text, maxChars).map { text.substring(it) }

    @Test
    fun `breaks between words to fit the line`() {
        val text = "대법원에서 올해 2월 상호관세 포함, 국가비상경제권한법과 관련된 모든 관세를 최종적으로 무효화시켰다."
        val result = phrases(text)
        assertTrue(result.all { it.length <= 16 })
        assertEquals(text, result.joinToString(" "))
    }

    @Test
    fun `ends a phrase early after a comma`() {
        assertEquals(
            listOf("한국, 일본, 유럽연합,", "대만 등은 대규모 대미 투자와"),
            phrases("한국, 일본, 유럽연합, 대만 등은 대규모 대미 투자와")
        )
    }

    @Test
    fun `a word longer than a phrase stands alone`() {
        assertEquals(
            listOf("짧은", "국가비상경제권한법과관련된", "말"),
            phrases("짧은 국가비상경제권한법과관련된 말", maxChars = 8)
        )
    }

    private val sentence = SpokenSentence(
        blockIndex = 0,
        range = TextRange(10, 40),
        text = "한국, 일본, 유럽연합, 대만 등은 대규모 대미 투자와"
    )
    private val state = SpeechState(
        source = SpeechSource.Article(1),
        sentences = listOf(sentence),
        currentIndex = 0,
        isPlaying = true,
        reportsWords = true,
        status = SpeechState.Status.READY
    )

    @Test
    fun `the title is the phrase with the word being read`() {
        // The word's range is in the block, where the sentence starts at 10
        val start = 10 + sentence.text.indexOf("대규모")
        assertEquals("대만 등은 대규모 대미 투자와", spokenTitle(state.copy(currentWord = TextRange(start, start + 3))))
        assertEquals("한국, 일본, 유럽연합,", spokenTitle(state))
    }

    @Test
    fun `the title is the whole sentence when paused or without words`() {
        assertEquals(sentence.text, spokenTitle(state.copy(isPlaying = false)))
        assertEquals(sentence.text, spokenTitle(state.copy(reportsWords = false)))
    }
}
