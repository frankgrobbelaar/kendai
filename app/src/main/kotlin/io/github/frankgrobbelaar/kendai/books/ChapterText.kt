package io.github.frankgrobbelaar.kendai.books

import org.jsoup.nodes.DataNode
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor
import org.readium.r2.shared.publication.Locator

/**
 * A chapter's text, two ways. [raw] is its body's text as the page has it, every line break and
 * soft hyphen of its file, which is what Readium finds the words to mark and go to in: the body's
 * `textContent`. [text] is what's searched and shown, as the page reads: each run of spaces and
 * line breaks is one space, a paragraph or a line break starts after one, and soft hyphens and the
 * like are gone.
 */
internal class ChapterText(
    val raw: String,
    val text: String,
    /** Where each letter of the [text] is in the [raw] text. */
    private val rawAt: IntArray,
    /**
     * Where each element asked for ([of]) starts, by its id, or an anchor's name: the letters
     * before it, as [lettersOf] counts them.
     */
    val places: Map<String, Int> = emptyMap(),
    /**
     * Where the pages of the printed book or PDF it was made from start in the [text], by their
     * numbers, as the chapter marks their breaks: EPUB's `pagebreak`s and ARIA's `doc-pagebreak`s.
     */
    val pages: List<Pair<String, Int>> = emptyList(),
) {
    /** The letters of the [raw] text, as [lettersOf] counts them. */
    private val letters by lazy { lettersIn(raw) }

    /** How many letters the [raw] text has, as [lettersOf] counts them. */
    val letterCount: Int
        get() = letters.length

    /** How many of the [raw] text's letters come before each of its characters, and its end. */
    private val lettersUpTo by lazy {
        IntArray(raw.length + 1).also { upTo ->
            for (at in raw.indices) upTo[at + 1] = upTo[at] + if (shows(raw[at])) 1 else 0
        }
    }

    /**
     * How many letters of the [raw] text, as [lettersOf] counts them, come before [at] in the
     * [text], or before its end.
     */
    fun lettersBefore(at: Int): Int =
        lettersUpTo[if (at in text.indices) rawAt[at] else if (at < 0) 0 else raw.length]

    /**
     * The words at [range] of the [text], which neither start nor end with a space, as the [raw]
     * text has them, with the raw text either side that Readium tells them from the same words
     * elsewhere in the chapter by.
     */
    fun quoteOf(range: IntRange): Locator.Text {
        val start = rawAt[range.first]
        val end = rawAt[range.last] + 1
        return Locator.Text(
            before = raw.substring((start - QUOTE_AROUND).coerceAtLeast(0), start),
            highlight = raw.substring(start, end),
            after = raw.substring(end, (end + QUOTE_AROUND).coerceAtMost(raw.length)),
        )
    }

    /**
     * Where [quote]'s words are in this chapter: the letters of its [raw] text they take, counting
     * anything but spaces and what doesn't show. They're found with the text either side, as the
     * page quoted them, which tells them from the same words elsewhere, and whatever their case:
     * the page quotes words as it shows them, which a book's style can put in capitals. Null if
     * they aren't found.
     */
    fun lettersOf(quote: Locator.Text): IntRange? {
        val words = lettersIn(quote.highlight.orEmpty())
        if (words.isEmpty()) return null
        val before = lettersIn(quote.before.orEmpty())
        val at = letters.indexOf(before + words + lettersIn(quote.after.orEmpty()))
        if (at < 0) return null
        val start = at + before.length
        return start until start + words.length
    }

    companion object {
        /** The text of a chapter's [body], and where in it the elements [ids] name start. */
        fun of(body: Element, ids: Set<String> = emptySet()): ChapterText =
            TextReader(ids).also { NodeTraversor.traverse(it, body) }.read()
    }
}

/**
 * Reads a chapter's text, a letter at a time, into the two ways [ChapterText] has it, noting where
 * the elements [ids] name start.
 */
private class TextReader(private val ids: Set<String>) : NodeVisitor {
    private val raw = StringBuilder()
    private val text = StringBuilder()
    private var rawAt = IntArray(ROOM)
    private val pages = mutableListOf<Pair<String, Int>>()

    /** The letters of the raw text so far, as [ChapterText.lettersOf] counts them. */
    private var rawLetters = 0
    private val places = mutableMapOf<String, Int>()

    override fun head(node: Node, depth: Int) {
        when (node) {
            is TextNode -> add(node.wholeText)
            // A script or a style in the body is in its text too, though not in what's read.
            is DataNode -> {
                raw.append(node.wholeData)
                rawLetters += lettersIn(node.wholeData).length
            }
            is Element -> {
                place(node)
                if (node.breaksLine()) space(at = raw.length)
                node.pageNumber()?.let { pages += it to text.length }
            }
        }
    }

    /** Notes where [element] starts, if it's asked for: by its id or, an anchor, by its name. */
    private fun place(element: Element) {
        if (ids.isEmpty()) return
        val name = element.attr("name").takeIf { element.normalName() == "a" }
        for (id in listOfNotNull(element.id(), name)) {
            if (id in ids && id !in places) places[id] = rawLetters
        }
    }

    override fun tail(node: Node, depth: Int) {
        if (node is Element && node.breaksLine()) space(at = raw.length)
    }

    private fun add(words: String) {
        for (c in words) {
            when {
                c.isWhitespace() -> space(at = raw.length)
                c !in UNSEEN -> {
                    letter(c, at = raw.length)
                    rawLetters++
                }
            }
            raw.append(c)
        }
    }

    /** A space, at [at] in the raw text, unless the text starts there or has one already. */
    private fun space(at: Int) {
        if (text.isNotEmpty() && text.last() != ' ') letter(' ', at)
    }

    private fun letter(c: Char, at: Int) {
        if (text.length == rawAt.size) rawAt = rawAt.copyOf(rawAt.size * 2)
        rawAt[text.length] = at
        text.append(c)
    }

    /** What's been read, without a space at the end. */
    fun read(): ChapterText {
        val length = if (text.endsWith(' ')) text.length - 1 else text.length
        return ChapterText(
            raw.toString(),
            text.substring(0, length),
            rawAt.copyOf(length),
            places,
            pages.toList(),
        )
    }
}

/**
 * The number of the page whose break this element marks, as it says it, or null if it doesn't mark
 * one.
 */
private fun Element.pageNumber(): String? {
    val marks = "pagebreak" in attr("epub:type").split(' ') || attr("role") == "doc-pagebreak"
    return if (marks) attr("aria-label").ifEmpty { attr("title") }.ifEmpty { text() } else null
}

/**
 * The letters of [text], as a page shows them, in small letters: anything but spaces and what
 * doesn't show.
 */
private fun lettersIn(text: String): String = buildString {
    for (c in text) if (shows(c)) append(c.lowercaseChar())
}

/** Whether [c] is a letter as a page shows it: anything but a space and what doesn't show. */
private fun shows(c: Char): Boolean = !c.isWhitespace() && c !in UNSEEN

/** Whether this element starts a line of its own, as a paragraph and a line break do. */
private fun Element.breaksLine(): Boolean = isBlock || normalName() == "br"

/**
 * What doesn't show, though a page can have it inside a word: soft hyphens and zero-width spaces.
 */
private val UNSEEN = setOf(Char(0xAD), Char(0x200B), Char(0x2060), Char(0xFEFF))

/** How much room for the letters' places a chapter's text starts with. */
private const val ROOM = 4_096

/** How much of the text either side of found words Readium is given to find them by. */
private const val QUOTE_AROUND = 60
