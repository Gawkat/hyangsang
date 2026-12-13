package dev.kettu.hyangsang.playback

import androidx.compose.ui.text.TextRange
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechTextTest {

    private fun spoken(text: String) = speechText(text).text

    @Test
    fun `leaves plain text as it is`() {
        val text = "시진핑 중국 국가주석이 13일(현지시간) 도착했다. 3~5일, 50%, 1·2위"
        assertEquals(text, spoken(text))
    }

    @Test
    fun `leaves out Latin and Hanja glosses after a word`() {
        assertEquals("주요 20개국 정상회의", spoken("주요 20개국(G20) 정상회의"))
        assertEquals("국가주석이 도착", spoken("국가주석(國家主席)이 도착"))
        assertEquals("정보기술 업계", spoken("정보기술(IT) 업계"))
    }

    @Test
    fun `keeps brackets with Hangul or only numbers`() {
        assertEquals("13일(현지시간)", spoken("13일(현지시간)"))
        assertEquals("베이징(5월)", spoken("베이징(5월)"))
        assertEquals("김모(35)씨", spoken("김모(35)씨"))
        assertEquals("MS(마이크로소프트)", spoken("MS(마이크로소프트)"))
    }

    @Test
    fun `keeps brackets that don't follow a word`() {
        assertEquals("미국 (AP) 발표", spoken("미국 (AP) 발표"))
    }

    @Test
    fun `reads headline Hanja as news means them`() {
        assertEquals("북 미사일 발사", spoken("北 미사일 발사"))
        assertEquals("러 우크라", spoken("露 우크라"))
        assertEquals("美 정부", spoken("美 정부"))
    }

    @Test
    fun `drops the equals signs of datelines`() {
        assertEquals("(워싱턴 연합뉴스) 이유미 특파원   제이미슨", spoken("(워싱턴=연합뉴스) 이유미 특파원 = 제이미슨"))
        assertEquals("1+1=2", spoken("1+1=2"))
    }

    @Test
    fun `drops symbols read by name`() {
        assertEquals("  존 오소프", spoken("▲ 존 오소프"))
        assertEquals("  다음", spoken("→ 다음"))
    }

    @Test
    fun `drops email addresses and links`() {
        assertEquals("홍길동 기자  ", spoken("홍길동 기자 hong@donga.com"))
        assertEquals("출처   입니다", spoken("출처 https://example.com/a?b=1 입니다"))
    }

    @Test
    fun `maps words back to the original`() {
        val original = "▲ 주요 20개국(G20) 정상회의가 北에서"
        val text = speechText(original)
        fun originalOf(word: String): String {
            val start = text.text.indexOf(word)
            val range = text.originalRange(start, start + word.length)
            return original.substring(range.start, range.end)
        }
        assertEquals("정상회의가", originalOf("정상회의가"))
        assertEquals("20개국", originalOf("20개국"))
        assertEquals("北에서", originalOf("북에서"))
    }

    @Test
    fun `maps a range past the end to the end`() {
        val text = speechText("정보기술(IT)")
        assertEquals(TextRange(8), text.originalRange(text.text.length, text.text.length))
    }
}
