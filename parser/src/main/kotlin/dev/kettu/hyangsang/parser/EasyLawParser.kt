package dev.kettu.hyangsang.parser

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI

/**
 * Pages from 찾기쉬운 생활법령정보 (easylaw.go.kr), the Ministry of Government Legislation's
 * plain-language guide to everyday law. Its update feed mixes several kinds of pages, of which
 * chapters of the law guides are read.
 */
class EasyLawParser : ContentsParser {
    companion object {
        const val HOST = "easylaw.go.kr"

        // A chapter of a law guide, which the feed's 생활법령 items link to. Its links to card news,
        // webtoons, cases from 솔로몬의 재판, news and notices lead to pages with little text or
        // none. Its 100문100답 items all link to the guide they're from, without the question, so
        // the page shows one of the guide's chapters instead
        private const val CHAPTER_PAGE = "/CSP/csp1/lifeLawDetail/getLifeLawDetail.do"

        // The guide and the chapter's section, topic and chapter numbers
        private val chapterParams = listOf("csmfldSeq", "itrfldNo", "itritmNo", "itrrlNo")

        // The chapter the page shows, as the numbers in chapterParams after the guide's. The site
        // renames its ids, so these are found by their classes and attributes instead
        private const val SHOWN_CHAPTER = "div[data-csm-seq][data-ccf-no]"
        private val shownChapterAttrs = listOf("data-ccf-no", "data-cci-no", "data-cnp-cls-no")

        // The page loads the chapter's text into this frame
        private const val FRAME = "div.law_static_content > iframe.law_static_content_frame"
        private const val LOADED_FRAME = "div.law_static_content > div.law_static_content_frame"

        // Blocks of a chapter are classed by their depth, e.g. "plv3", or "tplv2" inside a box
        private val blockClassRegex = Regex("""^plv(\d)""")

        /**
         * The page to download for a feed [link], or null when the link doesn't lead to an article.
         * Some links use http, which Android blocks, so they're changed to https.
         */
        fun articleUrl(link: String): String? {
            val url = link.trim().replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "https://")
            val uri = try {
                URI(url)
            } catch (_: Exception) {
                return null
            }
            if (uri.path != CHAPTER_PAGE) return null
            val params = queryParams(uri)
            return url.takeIf { chapterParams.all { !params[it].isNullOrEmpty() } }
        }

        private fun queryParams(uri: URI): Map<String, String> =
            uri.rawQuery.orEmpty().split('&').filter { '=' in it }
                .associate { it.substringBefore('=') to it.substringAfter('=') }
    }

    override fun recognizes(document: Document): Boolean =
        document.selectFirst(LOADED_FRAME) != null || document.selectFirst(FRAME) != null

    override fun frames(document: Document): List<Element> = document.select(FRAME)

    // A guide that doesn't exist redirects to the list of guides, and a chapter that doesn't
    // exist shows the guide's first chapter instead
    override fun isErrorPage(url: String, document: Document): Boolean {
        if (articleUrl(url) == null) return false
        val location = document.location().ifEmpty { return false }
        if (articleUrl(location) == null) return true
        val shown = document.selectFirst(SHOWN_CHAPTER) ?: return false
        val asked = try {
            queryParams(URI(location))
        } catch (_: Exception) {
            return false
        }
        return shownChapterAttrs.zip(chapterParams.drop(1)).any { (attr, param) ->
            shown.hasAttr(attr) && shown.attr(attr) != asked[param]
        }
    }

    override fun extractContents(document: Document, title: String?): List<ContentBlock> {
        val body = document.selectFirst(LOADED_FRAME)
            ?: return GenericContentsParser().extractContents(document, title)
        val footers = document.footers()
        // The bullets marking each depth, the links to regulation cards and the copy and bookmark
        // buttons
        body.select("span.ovmk, a.btrCard, a[onclick^=openBtrCard], button").remove()
        body.select("img[src^=http://]").forEach { it.attr("src", it.attr("src").replaceFirst("http://", "https://")) }
        // The chapter's sections and topics are its first two depths
        body.select("p").forEach { p ->
            val depth = blockClassRegex.find(p.className())?.groupValues?.get(1)?.toInt() ?: return@forEach
            when (depth) {
                1 -> p.tagName("h3")
                2 -> p.tagName("h4")
            }
        }
        return body.parseBlocks() + footers
    }

    // The note after the body with the date the information was last checked against the law,
    // and that it isn't legal advice
    private fun Document.footers(): List<ContentBlock> {
        val notice = selectFirst("section.law_notice") ?: return emptyList()
        return listOfNotNull(
            notice.selectFirst("h4")?.text(),
            notice.select("li").firstOrNull { "법률적 판단" in it.text() }?.text()
        ).map { it.replace(Regex("""\s+"""), " ").trim() }
            .filter { it.isNotEmpty() }
            .map { ContentBlock.Footer(it) }
    }
}
