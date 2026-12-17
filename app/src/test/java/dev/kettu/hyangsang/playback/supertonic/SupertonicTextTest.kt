package dev.kettu.hyangsang.playback.supertonic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.Normalizer

class SupertonicTextTest {
    private fun nfkd(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKD)

    @Test
    fun `prepare decomposes Hangul and adds an end mark`() {
        assertEquals("<ko>한.</ko>", SupertonicText.prepare("한"))
    }

    @Test
    fun `prepare keeps the sentence's own end mark`() {
        assertEquals("<ko>${nfkd("정말요?")}</ko>", SupertonicText.prepare("정말요?"))
    }

    @Test
    fun `prepare leaves out emoji and joins spaces`() {
        assertEquals("<ko>${nfkd("좋아요 정말.")}</ko>", SupertonicText.prepare(" 좋아요 😀  정말 "))
    }

    @Test
    fun `prepare reads quotes and dashes as the model knows them`() {
        assertEquals("<ko>${nfkd("\"좋다\" - 그는 말했다.")}</ko>", SupertonicText.prepare("“좋다” — 그는 말했다."))
    }

    @Test
    fun `a short sentence is one piece without the spaces around it`() {
        val text = "  짧은 문장입니다.  "
        assertEquals(listOf(2..10), SupertonicText.pieces(text))
    }

    @Test
    fun `nothing to read has no pieces`() {
        assertEquals(emptyList<IntRange>(), SupertonicText.pieces("   "))
    }

    @Test
    fun `a long sentence is split after commas into pieces that fit`() {
        val parts = listOf(
            "정부는 내년부터 청년 주거 지원을 크게 늘리겠다고 밝혔고",
            "지방자치단체들도 각자의 예산으로 비슷한 사업을 준비하고 있으며",
            "전문가들은 이번 정책이 실제 청년들의 생활에 어떤 변화를 줄지 지켜봐야 한다고 말했다."
        )
        val text = parts.joinToString(", ")
        val pieces = SupertonicText.pieces(text)

        assertTrue(pieces.size > 1)
        assertTrue(pieces.all { it.last - it.first + 1 <= SupertonicText.PIECE_CHARS })
        assertEquals(text, pieces.joinToString(" ") { text.substring(it.first, it.last + 1) })
        assertTrue(pieces.dropLast(1).all { text[it.last] == ',' })
    }

    @Test
    fun `a short part is read with what follows it`() {
        val rest = "유초등 전문 에듀테크 기업과 홍보법인이 초등학생 이상 자녀를 둔 학부모 587명을 대상으로 크리스마스 선물 흐름을 조사한 결과를 17일 발표했다."
        val text = "한편, $rest"
        assertTrue(text.length in 81..120)

        assertEquals(listOf(text.indices), SupertonicText.pieces(text))
    }

    @Test
    fun `a long part without commas is split between words`() {
        val text = (1..30).joinToString(" ") { "단어$it" } + "."
        assertTrue(text.length > 120)
        val pieces = SupertonicText.pieces(text)

        assertTrue(pieces.size > 1)
        assertTrue(pieces.all { it.last - it.first + 1 <= SupertonicText.PIECE_CHARS })
        assertEquals(text, pieces.joinToString(" ") { text.substring(it.first, it.last + 1) })
    }
}
