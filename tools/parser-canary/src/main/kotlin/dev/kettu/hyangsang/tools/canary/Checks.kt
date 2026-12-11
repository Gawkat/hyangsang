package dev.kettu.hyangsang.tools.canary

import dev.kettu.hyangsang.parser.ContentBlock
import dev.kettu.hyangsang.parser.ContentSpan

/*
 * Checks of a parsed article that need no known answer for it, so they work on articles nobody
 * has looked at. Each finds a way parsers break when a site changes its pages: the body is lost,
 * page furniture gets into it, or the text is mangled.
 */

private const val MIN_HANGUL = 50

// The lead is matched a sentence at a time, since some feeds join sentences from all over the
// article, and only by the start of each, since descriptions are cut short or edited, such as
// "어제" for the text's "어제(26일)". A sentence can end in a closing quote, as in digests listing quoted headings.
private val sentenceEnd = Regex("""(?<=[.!?。…]["'”’」』)]?)\s+""")
// The footer WordPress adds to its feeds' descriptions, which isn't in the text
private val wordPressFooter = Regex("""\s*The post .* appeared first on .*$""", RegexOption.DOT_MATCHES_ALL)
private const val MIN_SENTENCE_LETTERS = 15
private const val SENTENCE_PREFIX_LETTERS = 20

private const val MIN_DUPLICATE_LENGTH = 30

// How much of the text after leftover markup is looked for in the page, to tell it from text that
// only looks like markup
private const val LEFTOVER_CONTEXT = 10

// A tag before the title, as in "[속보]청해부대 임무 해역 확대"
private val titleTag = Regex("""^\s*\[[^\]]+]\s*""")

private val leftoverPatterns = listOf(
    Regex("""</?[a-zA-Z][a-zA-Z0-9]*[\s/>]"""),
    Regex("""&(nbsp|amp|lt|gt|quot|#\d+);"""),
    Regex("""\bfunction\s*\("""),
    Regex("""\b(window|document)\.[a-zA-Z]""")
)

// Copyright notes, which belong in a footer
private val boilerplatePatterns = listOf(
    Regex("""무단\s*전재"""),
    Regex("""재배포\s*금지"""),
    Regex("""저작권자\s*\(c\)""", RegexOption.IGNORE_CASE),
    Regex("""[ⓒ©]"""),
    Regex("""Copyright""", RegexOption.IGNORE_CASE)
)

/**
 * Whether a sentence of the [leads], the descriptions the feed and the page give the article, is
 * in the parsed text. They're written from the text, so a parser that lost the body or read the
 * wrong part of the page won't have them.
 *
 * Only sentences in the [pageText], the text of the whole page before parsing, are looked for,
 * since some descriptions are summaries written for the feed and the page's metadata, and a lead
 * that only repeats the [title] says nothing about the text. A sentence can start with the
 * writer, as in "김준일 | 시사평론가 2025년 대선 유세 당시…", whom the parser moves to the dateline.
 *
 * Null when the leads have no such sentence long enough.
 */
fun leadFound(
    blocks: List<ContentBlock>,
    leads: List<String>,
    title: String? = null,
    pageText: String? = null
): Boolean? {
    val body = blocks.joinToString("") { it.plainText() }.lettersOnly()
    val page = pageText?.lettersOnly()
    val datelines = blocks.filterIsInstance<ContentBlock.Dateline>()
        .map { it.text.lettersOnly() }
        .filter { it.isNotEmpty() }
    val titleLetters = title?.lettersOnly()
    val sentences = leads.filter { titleLetters.isNullOrEmpty() || it.lettersOnly() != titleLetters }
        .flatMap { it.replace(wordPressFooter, "").split(sentenceEnd) }
        .flatMap { sentence ->
            val letters = sentence.lettersOnly()
            val dateline = datelines.firstOrNull { letters.startsWith(it) }
            listOfNotNull(letters, dateline?.let { letters.removePrefix(it) })
                .map { it.take(SENTENCE_PREFIX_LETTERS) }
        }
        .filter { it.length >= MIN_SENTENCE_LETTERS && (page == null || it in page) }
    if (sentences.isEmpty()) return if (isWholeText(blocks, leads, titleLetters, page)) true else null
    return sentences.any { it in body }
}

// Whether a lead too short for a sentence is the whole text, as in posts of a print edition's
// pages as pictures, whose only text and description is the issue number, "어린이 경제신문 1380호"
private fun isWholeText(
    blocks: List<ContentBlock>,
    leads: List<String>,
    titleLetters: String?,
    page: String?
): Boolean {
    val text = blocks.filter { it is ContentBlock.Text || it is ContentBlock.Heading }
        .joinToString("") { it.plainText() }.lettersOnly()
    return text.isNotEmpty() && leads.any {
        val letters = it.lettersOnly()
        letters == text && letters != titleLetters && (page == null || letters in page)
    }
}

/**
 * Problems with the [blocks] parsed from an article titled [title], as short descriptions. A
 * short body is only a problem when [leadFound] didn't confirm it, as some articles are mostly
 * pictures, and when it's not the title without its tag, as breaking news can be only its
 * headline at first, "[속보]…". A repeated paragraph is only a problem when it's repeated more
 * often than in the [pageText], the text of the whole page before parsing, as some guides repeat
 * steps. Markup is only a problem when it's not in the [pageText], as text can show something like
 * markup, "<AI 특별기고는 2면에>".
 */
fun contentProblems(
    blocks: List<ContentBlock>,
    title: String?,
    leadFound: Boolean? = null,
    pageText: String? = null
): List<String> {
    val problems = mutableListOf<String>()
    val bodyBlocks = blocks.filter { it is ContentBlock.Text || it is ContentBlock.Heading }

    val hangul = bodyBlocks.sumOf { block -> block.plainText().count { it in '가'..'힣' } }
    if (hangul < MIN_HANGUL && leadFound != true && !bodyIsTaggedTitle(bodyBlocks, title)) {
        problems.add("only $hangul Hangul letters in the body")
    }

    val page = pageText?.singleSpaced()
    for (block in blocks) {
        val text = block.plainText()
        leftoverPatterns.asSequence()
            .flatMap { it.findAll(text) }
            .firstOrNull { match ->
                val shown = text.substring(match.range.first, minOf(text.length, match.range.last + 1 + LEFTOVER_CONTEXT))
                page == null || shown.singleSpaced() !in page
            }
            ?.let { match ->
                problems.add("markup or script left in the text: \"${match.value.trim()}\" in ${block.excerpt()}")
            }
    }
    for (block in bodyBlocks) {
        boilerplatePatterns.firstOrNull { it.containsMatchIn(block.plainText()) }?.let {
            problems.add("copyright note in the body: ${block.excerpt()}")
        }
    }

    bodyBlocks.filterIsInstance<ContentBlock.Text>()
        .map { it.text.singleSpaced() }
        .filter { it.length >= MIN_DUPLICATE_LENGTH }
        .groupingBy { it }.eachCount()
        .filter { (text, count) ->
            count > 1 && (page == null || count > Regex(Regex.escape(text)).findAll(page).count())
        }
        .keys.forEach { problems.add("repeated paragraph: ${excerpt(it)}") }

    val first = blocks.firstOrNull { it !is ContentBlock.Dateline }
    if (!title.isNullOrBlank() && first != null && first !is ContentBlock.Image &&
        first.plainText().lettersOnly() == title.lettersOnly()
    ) {
        problems.add("the title is repeated at the start of the body")
    }

    for (block in blocks) {
        when (block) {
            is ContentBlock.Text -> if (!block.spans.inBounds(block.text)) {
                problems.add("span out of bounds in ${block.excerpt()}")
            }
            is ContentBlock.Image -> {
                if (!block.url.startsWith("https://") && !block.url.startsWith("http://")) {
                    problems.add("image without an absolute URL: ${block.url.take(80)}")
                }
                if (!block.captionSpans.inBounds(block.caption.orEmpty())) {
                    problems.add("caption span out of bounds in ${block.excerpt()}")
                }
            }
            else -> Unit
        }
    }
    return problems
}

// Whether the body is only the title without the tag it starts with, such as "[속보]"
private fun bodyIsTaggedTitle(bodyBlocks: List<ContentBlock>, title: String?): Boolean {
    if (title == null || !titleTag.containsMatchIn(title)) return false
    val headline = title.replace(titleTag, "").lettersOnly()
    return headline.isNotEmpty() && bodyBlocks.joinToString("") { it.plainText() }.lettersOnly() == headline
}

private fun List<ContentSpan>.inBounds(text: String): Boolean =
    all { it.start >= 0 && it.end <= text.length && it.start < it.end }

private fun ContentBlock.plainText(): String = when (this) {
    is ContentBlock.Text -> text
    is ContentBlock.Heading -> text
    is ContentBlock.Dateline -> text
    is ContentBlock.Footer -> text
    is ContentBlock.Image -> caption.orEmpty()
    ContentBlock.Divider, ContentBlock.Break -> ""
}

private fun ContentBlock.excerpt(): String = excerpt(plainText())

private fun excerpt(text: String): String =
    "\"" + text.replace(Regex("""\s+"""), " ").let { if (it.length > 60) it.take(60) + "…" else it } + "\""

// Non-breaking spaces too, which parsers may turn into spaces
private fun String.singleSpaced(): String = replace(Regex("""[\s\u00A0]+"""), " ").trim()

// Letters and digits only, so differences in spacing and punctuation don't matter
private fun String.lettersOnly(): String = filter { it.isLetterOrDigit() }
