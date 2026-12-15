package dev.kettu.hyangsang.parser

import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertFalse
import junit.framework.TestCase.assertNull
import junit.framework.TestCase.assertTrue
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.Test

class EasyLawParserTest {
    private val parser = EasyLawParser()

    private val chapterUrl = "https://www.easylaw.go.kr/CSP/csp1/lifeLawDetail/getLifeLawDetail.do?" +
        "csmfldSeq=572&itrfldNo=3&itritmNo=1&itrrlNo=1"
    private val frameUrl = "https://www.easylaw.go.kr/CSA/template/hwp/csm/572/3-1-1-39/parsed/content.view.html"

    // A chapter page whose text is in a frame, the way the site serves it
    private fun page(frame: String = "/CSA/template/hwp/csm/572/3-1-1-39/parsed/content.view.html") = """
        <html><body><main>
          <div id="div_lawDetailRecent" class="blind" hidden data-csm-seq="572" data-ccf-no="3" data-cci-no="1" data-cnp-cls-no="1"></div>
          <div class="law_rule_header main_title"><h2 id="lawRuleTitle">집합투자기구와 펀드</h2></div>
          <div id="div_lawContent" class="law_detail_content">
            <div class="law_article law_static_content">
              <iframe class="law_static_content_frame" src="$frame" title="생활법령 본문: 집합투자기구와 펀드"></iframe>
            </div>
          </div>
          <section class="law_notice">
            <h4>이 정보는 2026-10-15 기준으로 작성된 것입니다.</h4>
            <ul class="bullet-list type02">
              <li>생활법령은 법제처와 관계 행정기관의 검토를 거쳐 제공됩니다.</li>
              <li>구체적인 사건에 대한 법률적 판단은 전문가의 상담을 받으시기 바랍니다.</li>
            </ul>
          </section>
        </main></body></html>
    """.trimIndent()

    // Loads [pageHtml] with its frame through ArticleParser, as the app does
    private fun load(pageHtml: String, frameHtml: String, url: String = chapterUrl): Document =
        ArticleParser().load(url) { requested ->
            if (requested.startsWith(frameUrl)) Jsoup.parse(frameHtml, requested)
            else Jsoup.parse(pageHtml, requested)
        }

    @Test
    fun `extracts a chapter of a law guide`() {
        val document = load(readSample("easylaw_chapter_sample.html"), readSample("easylaw_chapter_frame.html"))
        assertTrue(parser.recognizes(document))
        assertFalse(parser.isErrorPage(chapterUrl, document))

        val result = parser.extractContents(
            document,
            "(생활법령) 금융투자자(펀드) > 집합투자기구(펀드) > 집합투자기구 개념 > 집합투자기구와 펀드"
        )

        assertEquals(
            listOf(
                ContentBlock.Heading("집합투자기구와 집합투자", 3),
                ContentBlock.Heading("펀드와 집합투자기구", 4)
            ),
            result.take(2)
        )
        val texts = result.filterIsInstance<ContentBlock.Text>()
        assertTrue(texts.first().text.startsWith("“펀드(Fund)”란 집합투자를 위해"))
        assertTrue(texts.any { it.text.startsWith("「자본시장과 금융투자업에 관한 법률」에서 “집합투자기구”란") })
        // From the table of legal forms
        assertTrue(texts.any { it.text == "회사형 집합투자기구" })
        // The links to regulation cards
        assertTrue(texts.none { "규제「" in it.text })
        // The bullets marking the depths. Boxes have bullets of their own in their text
        assertTrue(texts.none { it.text.startsWith("- ") })
        // Nothing from the rest of the page, such as its Q&A or menus
        assertTrue(texts.none { "펀드(집합투자기구)의 종류가 너무 많아서" in it.text || "개인정보처리방침" in it.text })

        assertEquals(
            listOf(
                ContentBlock.Footer("이 정보는 2026-10-15 기준으로 작성된 것입니다."),
                ContentBlock.Footer("구체적인 사건에 대한 법률적 판단은 전문가의 상담을 받으시기 바랍니다.")
            ),
            result.takeLast(2)
        )
    }

    @Test
    fun `parses the depths, boxes and tables of a chapter`() {
        val frame = """
            <!doctype html><html><head><link rel="stylesheet" href="/CSA/css/hwpView.css"></head><body>
            <p class="plv1 ovmkp1 cst-a tal"><span class="ovmk ovmk1">□ </span>절 제목</p>
            <div class="spaceDiv"></div>
            <p class="plv2 ovmkp2 cst-a tal"><span class="ovmk ovmk2">○ </span>항목 제목</p>
            <p class="plv3 ovmkp3 cst-a tal"><span class="ovmk ovmk3">- </span>본문은 <a href="http://www.law.go.kr/">「법」 제2조</a>를 따릅니다(<a href="#" class="btrCard" onclick="openBtrCard('1', '2');return false;">규제</a><a href="https://www.law.go.kr/">「법」 제3조</a>).</p>
            <p class="plv4 ovmkp4 cst-a tal"><span class="ovmk ovmk4">ㆍ </span>목록 항목</p>
            <div class="tplv3"><div class="highlightBDiv">
              <p class="tplv1 cphi115 cst-d tal">※ 상자 <strong>안의</strong> 글</p>
            </div></div>
            <div class="tplv4 tblwrap"><table><tbody>
              <tr><td><p class="HStyle0 tac"><span>표 제목</span></p></td></tr>
              <tr><td><p class="HStyle0"><span>표 내용</span></p></td></tr>
            </tbody></table></div>
            <p class="tplv2 tar">&lt;출처: 금융감독원&gt;</p>
            <div class="tplv3"><img src="images/chart.png" alt="도표"></div>
            </body></html>
        """.trimIndent()

        val document = load(page(), frame)
        val result = parser.extractContents(document, "(생활법령) 금융투자자(펀드) > 집합투자기구와 펀드")

        assertEquals(
            listOf(
                ContentBlock.Heading("절 제목", 3),
                ContentBlock.Heading("항목 제목", 4),
                ContentBlock.Text("본문은 「법」 제2조를 따릅니다(「법」 제3조)."),
                ContentBlock.Text("목록 항목"),
                ContentBlock.Text("※ 상자 안의 글", listOf(ContentSpan(5, 7, SpanType.BOLD))),
                ContentBlock.Text("표 제목"),
                ContentBlock.Text("표 내용"),
                ContentBlock.Text("<출처: 금융감독원>"),
                // Relative to the frame, not the page
                ContentBlock.Image(
                    url = "https://www.easylaw.go.kr/CSA/template/hwp/csm/572/3-1-1-39/parsed/images/chart.png",
                    caption = "도표"
                ),
                ContentBlock.Footer("이 정보는 2026-10-15 기준으로 작성된 것입니다."),
                ContentBlock.Footer("구체적인 사건에 대한 법률적 판단은 전문가의 상담을 받으시기 바랍니다.")
            ),
            result
        )
    }

    @Test
    fun `doesn't recognize a page without the frame`() {
        val document = Jsoup.parse("<html><body><div id='div_lawContent'><p>본문</p></div></body></html>", chapterUrl)

        assertFalse(parser.recognizes(document))
    }

    @Test
    fun `a chapter that doesn't exist is an error page`() {
        // The site shows the guide's first chapter, 3-1-1, for a chapter it doesn't have
        val missing = "https://www.easylaw.go.kr/CSP/csp1/lifeLawDetail/getLifeLawDetail.do?" +
            "csmfldSeq=572&itrfldNo=99&itritmNo=1&itrrlNo=1"

        assertTrue(parser.isErrorPage(missing, Jsoup.parse(page(), missing)))
        assertFalse(parser.isErrorPage(chapterUrl, Jsoup.parse(page(), chapterUrl)))
    }

    @Test
    fun `a guide that doesn't exist is an error page`() {
        val missing = "https://www.easylaw.go.kr/CSP/csp1/lifeLawDetail/getLifeLawDetail.do?" +
            "csmfldSeq=999999&itrfldNo=1&itritmNo=1&itrrlNo=1"
        val list = Jsoup.parse(
            "<html><body><h1>주제별 생활법령</h1></body></html>",
            "https://www.easylaw.go.kr/CSP/csp1/themeLaw/getThemeLawList.do"
        )

        assertTrue(parser.isErrorPage(missing, list))
    }

    @Test
    fun `articleUrl keeps chapters and upgrades http`() {
        assertEquals(chapterUrl, EasyLawParser.articleUrl(chapterUrl))
        assertEquals(chapterUrl, EasyLawParser.articleUrl(chapterUrl.replace("https://", "http://")))
    }

    @Test
    fun `articleUrl drops questions, cases, card news, webtoons and news`() {
        listOf(
            // 100문100답, which link to the guide without the question
            "https://www.easylaw.go.kr/CSP/csp1/lifeLawDetail/getLifeLawDetail.do?csmfldSeq=3019#lawAccPanel02",
            "https://www.easylaw.go.kr/CSP/csp3/solomon/getSolomonDetail.do?slmnTrialSeq=2345",
            "https://www.easylaw.go.kr/CSP/csp1/cardNews/getCardNews.do?easycsmlsKwrdSeq=2410",
            "https://www.easylaw.go.kr/CSP/csp3/webtoon/getWebtoonDetail.do?webtoonSeq=1",
            "https://www.easylaw.go.kr/CSP/csp2/issueLaw/getIssueLawDetail.do?ntcMttrSeq=1793",
            "https://www.easylaw.go.kr/CSP/csp2/newContents/getNewContentsDetail.do?ntcMttrSeq=1794",
            "https://www.easylaw.go.kr/CSP/csp2/notice/getNoticeDetail.do?ntcMttrSeq=1791",
            "https://www.easylaw.go.kr/CSP/Main.do",
            // The old site's pages, which now redirect to the home page
            "https://www.easylaw.go.kr/CSP/CnpClsMain.laf?popMenu=ov&csmSeq=1651&ccfNo=1&cciNo=1&cnpClsNo=1"
        ).forEach { assertNull(it, EasyLawParser.articleUrl(it)) }
    }
}
