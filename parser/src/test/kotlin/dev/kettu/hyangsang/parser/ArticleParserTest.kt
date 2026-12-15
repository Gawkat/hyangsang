package dev.kettu.hyangsang.parser

import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertFalse
import junit.framework.TestCase.assertTrue
import org.jsoup.Jsoup
import org.junit.Test

class ArticleParserTest {
    private val articleParser = ArticleParser()

    @Test
    fun `should use BbcNewsParser for BBC URLs`() {
        val url = "https://feeds.bbci.co.uk/korean/rss.xml"
        val doc = Jsoup.parse("<html><body><main><p>BBC Contents</p></main></body></html>")

        val result = articleParser.parse(url, doc)
        assertTrue(result.any { it is ContentBlock.Text && it.text == "BBC Contents" })
    }

    @Test
    fun `should use YonhapNewsParser for Yonhap URLs`() {
        val url = "https://www.yna.co.kr/rss/entertainment.xml"
        val doc = Jsoup.parse("<html><body><article><p>Yonhap Contents</p></article></body></html>")

        val result = articleParser.parse(url, doc)
        assertTrue(result.any { it is ContentBlock.Text && it.text == "Yonhap Contents" })
    }

    @Test
    fun `should use EasyLawParser for easylaw URLs`() {
        val url = "https://www.easylaw.go.kr/CSP/csp1/lifeLawDetail/getLifeLawDetail.do?csmfldSeq=1&itrfldNo=1&itritmNo=1&itrrlNo=1"
        val doc = Jsoup.parse("<html><body><div id=\"div_lawContent\"><div class=\"law_static_content\"><iframe class=\"law_static_content_frame\"></iframe></div></div></body></html>")

        assertTrue(articleParser.parserFor(url, doc) is EasyLawParser)
    }

    @Test
    fun `load puts the frames a parser reads in place of them`() {
        val url = "https://www.easylaw.go.kr/CSP/csp1/lifeLawDetail/getLifeLawDetail.do?csmfldSeq=1&itrfldNo=1&itritmNo=1&itrrlNo=1"
        val page = "<html><body><div id=\"div_lawContent\"><div class=\"law_static_content\"><iframe class=\"law_static_content_frame\" src=\"/CSA/1/content.view.html\"></iframe></div></div></body></html>"
        val frame = "<html><body><p class=\"plv3\">EasyLaw <a href=\"other.html\">Contents</a></p></body></html>"
        val fetched = mutableListOf<String>()

        val document = articleParser.load(url) {
            fetched.add(it)
            Jsoup.parse(if (it == url) page else frame, it)
        }

        assertEquals(listOf(url, "https://www.easylaw.go.kr/CSA/1/content.view.html"), fetched)
        assertEquals(
            "https://www.easylaw.go.kr/CSA/1/other.html",
            document.selectFirst("div.law_static_content_frame a")?.attr("href")
        )
        assertEquals(listOf(ContentBlock.Text("EasyLaw Contents")), articleParser.parse(url, document))
    }

    @Test
    fun `load downloads only the page for parsers without frames`() {
        val url = "https://www.yna.co.kr/view/AKR1"
        val fetched = mutableListOf<String>()

        articleParser.load(url) {
            fetched.add(it)
            Jsoup.parse("<html><body><iframe src=\"/ad.html\"></iframe></body></html>", it)
        }

        assertEquals(listOf(url), fetched)
    }

    @Test
    fun `should use SlowNewsParser for slownews URLs`() {
        val url = "https://slownews.kr/167638"
        val doc = Jsoup.parse(
            """
            <html><body><article class="single-entry"><div class="entry-content">
                <p>SlowNews Contents</p><div class="social_share"><img src="share.svg"></div>
            </div></article></body></html>
            """.trimIndent()
        )

        val result = articleParser.parse(url, doc)
        assertEquals(listOf(ContentBlock.Text("SlowNews Contents")), result)
    }

    @Test
    fun `should use DongaNewsParser for donga URLs`() {
        val url = "https://www.donga.com/news/Politics/article/all/20261010/134817496/1"
        val doc = Jsoup.parse(
            """
            <html><body><section class="news_view">Donga Contents<br><br><div class='view_m_adK'><div class='a1'></div></div></section></body></html>
            """.trimIndent()
        )

        val result = articleParser.parse(url, doc)
        assertEquals(listOf(ContentBlock.Text("Donga Contents")), result)
    }

    @Test
    fun `articleUrl leaves links from other sites as they are`() {
        val url = "http://www.yna.co.kr/view/AKR1"
        assertEquals(url, ArticleParser.articleUrl(url))
    }

    @Test
    fun `articleUrl encodes spaces in links`() {
        assertEquals(
            "https://www.donga.com/news/K-TECH%20Global%20Leaders/article/all/20261105/134974654/1",
            ArticleParser.articleUrl(" https://www.donga.com/news/K-TECH Global Leaders/article/all/20261105/134974654/1")
        )
    }

    @Test
    fun `should use DongaNewsParser for donga URLs with spaces`() {
        // As stored before articleUrl encoded them
        val url = "https://www.donga.com/news/K-TECH Global Leaders/article/all/20261105/134974654/1"
        val doc = Jsoup.parse("<html><body><section class=\"news_view\">Donga Contents</section></body></html>")

        assertTrue(articleParser.parserFor(url, doc) is DongaNewsParser)
    }

    @Test
    fun `articleUrl drops easylaw links without an article`() {
        assertEquals(null, ArticleParser.articleUrl("https://www.easylaw.go.kr/CSP/csp1/cardNews/getCardNews.do?easycsmlsKwrdSeq=1"))
    }

    @Test
    fun `should use NdSoftNewsParser for pages on the ND Soft CMS`() {
        val url = "https://www.mediatoday.co.kr/news/articleView.html?idxno=1"
        val doc = Jsoup.parse(
            """
            <html><body>
                <nav><p>Navigation</p></nav>
                <article id="article-view-content-div"><p>ND Soft Contents</p></article>
                <article class="article-copy">Copyright</article>
            </body></html>
            """.trimIndent()
        )

        val result = articleParser.parse(url, doc)
        assertEquals(
            listOf(ContentBlock.Text("ND Soft Contents"), ContentBlock.Footer("Copyright")),
            result
        )
    }

    @Test
    fun `should use GenericContentsParser for unknown URLs`() {
        val url = "https://example.com/article"
        val doc =
            Jsoup.parse("<html><body><article><p>Hello <b>World</b></p></article></body></html>")

        val result = articleParser.parse(url, doc)
        val textBlock = result.first() as ContentBlock.Text
        assertEquals("Hello World", textBlock.text)
        assertEquals(1, textBlock.spans.size)
        assertEquals(SpanType.BOLD, textBlock.spans.first().type)
        assertEquals(6, textBlock.spans.first().start)
        assertEquals(11, textBlock.spans.first().end)
    }

    @Test
    fun `should parse images and headings`() {
        val url = "https://example.com/article"
        val html = """
            <html>
            <body>
                <article>
                    <h1>Main Title</h1>
                    <p>Paragraph 1</p>
                    <figure>
                        <img src="https://example.com/img.jpg" alt="Alt Text">
                        <figcaption>Image <b>Caption</b></figcaption>
                    </figure>
                </article>
            </body>
            </html>
        """.trimIndent()
        val doc = Jsoup.parse(html)
        doc.setBaseUri("https://example.com")

        val result = articleParser.parse(url, doc)

        assertEquals(3, result.size)
        assertTrue(result[0] is ContentBlock.Heading)
        assertEquals("Main Title", (result[0] as ContentBlock.Heading).text)

        assertTrue(result[1] is ContentBlock.Text)
        assertEquals("Paragraph 1", (result[1] as ContentBlock.Text).text)

        assertTrue(result[2] is ContentBlock.Image)
        val imageBlock = result[2] as ContentBlock.Image
        assertEquals("https://example.com/img.jpg", imageBlock.url)
        assertEquals("Image Caption", imageBlock.caption)
        assertEquals(1, imageBlock.captionSpans.size)
        assertEquals(SpanType.BOLD, imageBlock.captionSpans.first().type)
        assertEquals(6, imageBlock.captionSpans.first().start)
        assertEquals(13, imageBlock.captionSpans.first().end)
    }

    @Test
    fun `should parse image dimensions and skip tracking pixels`() {
        val url = "https://example.com/article"
        val html = """
            <html>
            <body>
                <article>
                    <figure>
                        <img src="https://example.com/sized.jpg" width="640px" height="360">
                    </figure>
                    <img src="https://example.com/unsized.jpg" width="100%">
                    <img src="https://example.com/pixel.gif" width="1" height="1">
                </article>
            </body>
            </html>
        """.trimIndent()
        val doc = Jsoup.parse(html)
        doc.setBaseUri("https://example.com")

        val result = articleParser.parse(url, doc)

        assertEquals(2, result.size)
        val sized = result[0] as ContentBlock.Image
        assertEquals(640, sized.width)
        assertEquals(360, sized.height)

        val unsized = result[1] as ContentBlock.Image
        assertEquals("https://example.com/unsized.jpg", unsized.url)
        assertEquals(null, unsized.width)
        assertEquals(null, unsized.height)
    }

    @Test
    fun `should extract Yonhap dateline`() {
        val html = """
            <html>
            <body>
                <div class="story-news article">
                    <p>(파리=연합뉴스) 송진원 특파원 = 프랑스 파리에서...</p>
                </div>
            </body>
            </html>
        """.trimIndent()
        val doc = Jsoup.parse(html)

        val parser = YonhapNewsParser()
        val result = parser.extractContents(doc)

        assertEquals(2, result.size)
        assertTrue(result[0] is ContentBlock.Dateline)
        assertEquals("(파리=연합뉴스) 송진원 특파원", (result[0] as ContentBlock.Dateline).text)

        assertTrue(result[1] is ContentBlock.Text)
        assertEquals("프랑스 파리에서...", (result[1] as ContentBlock.Text).text)
    }

    @Test
    fun `should extract BBC byline`() {
        val html = """
            <html>
            <body>
                <main>
                    <section data-testid="byline">
                        <strong id="article-byline">기사 관련 정보</strong>
                        <ul>
                            <li>
                                <span>기자, </span><span>소피아 페헤이라 산투스</span>
                            </li>
                            <li>
                                <div><span>게재 시간 </span><time datetime="2026-08-01">8시간 전</time></div>
                            </li>
                            <li>
                                <div data-testid="read-time"><span>읽는 시간: 4 분</span></div>
                            </li>
                        </ul>
                    </section>
                    <p>Main content start.</p>
                </main>
            </body>
            </html>
        """.trimIndent()
        val doc = Jsoup.parse(html)
        val parser = BbcNewsParser()
        val result = parser.extractContents(doc)

        assertEquals(2, result.size)
        assertTrue(result[0] is ContentBlock.Dateline)
        assertEquals("기자, 소피아 페헤이라 산투스", (result[0] as ContentBlock.Dateline).text)

        assertTrue(result[1] is ContentBlock.Text)
        assertEquals("Main content start.", (result[1] as ContentBlock.Text).text)
    }

    @Test
    fun `site parsers don't recognize pages in another layout`() {
        val doc = Jsoup.parse("<html><body><div class='other-layout'><p>본문</p></div></body></html>")
        listOf(
            BbcNewsParser(), YonhapNewsParser(), SbsNewsParser(), HaniNewsParser(), EasyLawParser(),
            NdSoftNewsParser(), SlowNewsParser(), DongaNewsParser()
        ).forEach { assertFalse(it::class.simpleName, it.recognizes(doc)) }
    }

    @Test
    fun `site parsers recognize the saved samples`() {
        mapOf(
            "bbc_sample.html" to BbcNewsParser(),
            "yonhap_sample.htm" to YonhapNewsParser(),
            "sbs_sample.html" to SbsNewsParser(),
            "hani_sample.html" to HaniNewsParser(),
            "easylaw_chapter_sample.html" to EasyLawParser(),
            "kids_donga_sample.html" to NdSoftNewsParser(),
            "slownews_sample.html" to SlowNewsParser(),
            "slownews_letter_sample.html" to SlowNewsParser(),
            "donga_sample.html" to DongaNewsParser(),
            "donga_wire_sample.html" to DongaNewsParser()
        ).forEach { (name, parser) ->
            assertTrue(name, parser.recognizes(Jsoup.parse(readSample(name))))
        }
    }

    @Test
    fun `parserFor picks ND Soft pages by their layout`() {
        val url = "https://www.mediatoday.co.kr/news/articleView.html?idxno=1"
        val ndSoft = Jsoup.parse("<div id='article-view-content-div'><p>본문</p></div>")
        val other = Jsoup.parse("<article><p>본문</p></article>")

        assertTrue(articleParser.parserFor(url, ndSoft) is NdSoftNewsParser)
        assertTrue(articleParser.parserFor(url, other) is GenericContentsParser)
    }

    @Test
    fun `pageTitle prefers the Open Graph title`() {
        val doc = Jsoup.parse(
            "<html><head><title>기사 제목 | 신문</title>" +
                "<meta property=\"og:title\" content=\" 기사 제목 \"></head></html>"
        )
        assertEquals("기사 제목", ArticleParser.pageTitle(doc))
    }

    @Test
    fun `pageTitle falls back to the title element`() {
        assertEquals("제목", ArticleParser.pageTitle(Jsoup.parse("<title> 제목 </title>")))
        assertEquals(null, ArticleParser.pageTitle(Jsoup.parse("<p>본문</p>")))
    }
}
