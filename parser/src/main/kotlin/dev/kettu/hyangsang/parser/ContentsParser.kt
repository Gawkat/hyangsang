package dev.kettu.hyangsang.parser

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

interface ContentsParser {
    // The title is the one shown above the article, from the feed, for parsers that need to
    // drop a copy of it from the body
    fun extractContents(document: Document, title: String? = null): List<ContentBlock>

    /**
     * Whether the page has the layout this parser was written for. When it doesn't, the parser
     * falls back to reading the page like any other, which usually means the site has changed
     * its layout. Check it before [extractContents], which changes the document.
     */
    fun recognizes(document: Document): Boolean = true

    /**
     * Whether the page is the site's error page for a missing article, served as if it were the
     * article. [url] is the page that was asked for, and the document's location is where it
     * ended up. Check it before [extractContents], which changes the document.
     */
    fun isErrorPage(url: String, document: Document): Boolean = false

    /**
     * The frames of the page that hold the article, such as an iframe the site loads the text
     * into. [ArticleParser.load] downloads each and puts its body in place of the frame, as a div
     * with the frame's classes, before the page is parsed.
     */
    fun frames(document: Document): List<Element> = emptyList()
}

fun Element.parseBlocks(): List<ContentBlock> {
    val blocks = mutableListOf<ContentBlock>()
    for (element in this.children()) {
        when (element.tagName()) {
            "h1", "h2", "h3", "h4" -> {
                val text = element.text().trim()
                if (text.isNotEmpty()) {
                    blocks.add(ContentBlock.Heading(text, element.tagName().last().digitToInt()))
                }
            }

            "p", "li", "blockquote" -> {
                val (text, spans) = element.extractTextAndSpans()
                if (text.isNotBlank()) {
                    blocks.add(ContentBlock.Text(text, spans))
                }
            }

            "img" -> {
                val url = element.absUrl("src")
                if (url.isNotEmpty() && !element.isTrackingPixel()) {
                    blocks.add(
                        ContentBlock.Image(
                            url = url,
                            caption = element.attr("alt").takeIf { it.isNotBlank() },
                            width = element.dimensionAttr("width"),
                            height = element.dimensionAttr("height")
                        )
                    )
                }
            }

            "figure" -> {
                val img = element.select("img").firstOrNull()
                val figcaption = element.select("figcaption").firstOrNull()

                val (captionText, captionSpans) = figcaption?.extractTextAndSpans()
                    ?: (img?.attr("alt") to emptyList())

                val url = img?.absUrl("src") ?: ""
                if (img != null && url.isNotEmpty() && !img.isTrackingPixel()) {
                    blocks.add(
                        ContentBlock.Image(
                            url = url,
                            caption = captionText?.takeIf { it.isNotBlank() },
                            captionSpans = captionSpans,
                            width = img.dimensionAttr("width"),
                            height = img.dimensionAttr("height")
                        )
                    )
                }
            }

            else -> {
                val nested = element.parseBlocks()
                blocks.addAll(nested)
            }
        }
    }
    return blocks
}

// Only plain pixel values are usable; things like "100%" are ignored
private fun Element.dimensionAttr(name: String): Int? =
    attr(name).trim().removeSuffix("px").toIntOrNull()?.takeIf { it > 0 }

private fun Element.isTrackingPixel(): Boolean =
    attr("width").trim() in setOf("0", "1") || attr("height").trim() in setOf("0", "1")

/**
 * The element's text with its bold and italic spans. [noteFor] gives the note an element marks,
 * if it's a footnote marker, which then becomes a NOTE span.
 */
fun Element.extractTextAndSpans(noteFor: (Element) -> String? = { null }): Pair<String, List<ContentSpan>> {
    val sb = StringBuilder()
    val spans = mutableListOf<ContentSpan>()

    fun traverse(node: Node) {
        when (node) {
            is TextNode -> {
                val text = node.text()
                sb.append(if (sb.endsWith('\n')) text.trimStart() else text)
            }

            // A line break within the paragraph, such as between the lines of a poem. More than
            // two in a row are kept as two, a blank line
            is Element if node.tagName() == "br" -> {
                while (sb.endsWith(' ')) sb.setLength(sb.length - 1)
                if (sb.isNotBlank() && !sb.endsWith("\n\n")) sb.append('\n')
            }

            is Element -> {
                val start = sb.length
                val note = noteFor(node)
                val type = when {
                    note != null -> SpanType.NOTE
                    node.tagName() == "b" || node.tagName() == "strong" -> SpanType.BOLD
                    node.tagName() == "i" || node.tagName() == "em" -> SpanType.ITALIC
                    else -> null
                }
                for (child in node.childNodes()) {
                    traverse(child)
                }
                if (type != null) {
                    val end = sb.length
                    if (end > start) {
                        spans.add(ContentSpan(start, end, type, note))
                    }
                }
            }
        }
    }

    for (child in this.childNodes()) {
        traverse(child)
    }
    // Spans can end in whitespace that's trimmed, such as before a <br>
    val text = sb.toString().trim()
    val leading = sb.length - sb.trimStart().length
    return text to spans.mapNotNull {
        val start = (it.start - leading).coerceIn(0, text.length)
        val end = (it.end - leading).coerceIn(0, text.length)
        if (end > start) it.copy(start = start, end = end) else null
    }
}
