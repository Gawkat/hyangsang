package dev.kettu.hyangsang.parser

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI

class ArticleParser {
    companion object {
        // Raise when a parser change should reach articles already stored. Older ones are
        // parsed again the next time they're opened
        const val VERSION = 2

        /**
         * The page to download for a [link] from a feed, or null when it doesn't lead to an
         * article. Some feeds also list pages without text, or pages that are broken.
         */
        fun articleUrl(link: String): String? {
            val url = encodeSpaces(link)
            return when (hostOf(url)) {
                EasyLawParser.HOST -> EasyLawParser.articleUrl(url)
                else -> url
            }
        }

        /** The title a page gives itself, for a link that was shared without one. */
        fun pageTitle(document: Document): String? =
            document.selectFirst("meta[property=og:title]")?.attr("content")?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: document.title().trim().takeIf { it.isNotEmpty() }

        private fun hostOf(url: String): String = try {
            URI(encodeSpaces(url)).host.removePrefix("www.")
        } catch (_: Exception) {
            ""
        }

        // Links can have spaces, which aren't allowed in a URL, such as 동아일보's for sections
        // named in English, "/news/K-TECH Global Leaders/article/...". Browsers encode them
        private fun encodeSpaces(url: String): String = url.trim().replace(" ", "%20")
    }

    /**
     * Downloads the page at [url] with [fetch], along with the frames its parser reads the
     * article from (see [ContentsParser.frames]), which are put in place of the frames.
     */
    fun load(url: String, fetch: (String) -> Document): Document {
        val document = fetch(url)
        for (frame in parserFor(url, document).frames(document)) {
            val src = frame.absUrl("src")
            if (src.isEmpty()) continue
            val body = fetch(src).body()
            // Links and images relative to the frame would be read against the page otherwise
            body.select("[href]").forEach { it.attr("href", it.absUrl("href")) }
            body.select("[src]").forEach { it.attr("src", it.absUrl("src")) }
            frame.replaceWith(
                Element("div").attr("class", frame.className()).attr("data-src", src)
                    .appendChildren(body.childNodes().toList())
            )
        }
        return document
    }

    private val defaultParser = GenericContentsParser()
    private val ndSoftParser = NdSoftNewsParser()

    private val parsers = mapOf(
        "feeds.bbci.co.uk" to BbcNewsParser(),
        "bbc.com" to BbcNewsParser(),
        "yna.co.kr" to YonhapNewsParser(),
        "news.sbs.co.kr" to SbsNewsParser(),
        "hani.co.kr" to HaniNewsParser(),
        EasyLawParser.HOST to EasyLawParser(),
        SlowNewsParser.HOST to SlowNewsParser(),
        DongaNewsParser.HOST to DongaNewsParser()
    )

    fun parse(url: String, document: Document, title: String? = null): List<ContentBlock> =
        parserFor(url, document).extractContents(document, title)

    /**
     * Whether the page at [url] is an error page for a missing article that was served like the
     * article, so that it isn't stored as one. Check it before [parse], which changes the document.
     */
    fun isErrorPage(url: String, document: Document): Boolean =
        parserFor(url, document).isErrorPage(url, document) ||
                ErrorPages.looksLikeErrorPage(url, document)

    /** The parser that reads the page at [url], or [GenericContentsParser] for other sites. */
    fun parserFor(url: String, document: Document): ContentsParser {
        // Sites on ND Soft's CMS are recognised by the page rather than listed, as there are many
        return parsers[hostOf(url)]
            ?: ndSoftParser.takeIf { it.recognizes(document) }
            ?: defaultParser
    }
}