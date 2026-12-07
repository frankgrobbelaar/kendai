package io.github.frankgrobbelaar.kendai.speech

import kotlin.streams.asSequence
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.getOrElse

/**
 * A page of a book on the screen: the chapter it's in, by its resource's [href], and how far
 * through that resource the page runs, from [start] to [end] of the way, as Readium's reader says.
 * If the page could say, [firstLetter] is where its first text is in the chapter's: how many
 * letters, counting anything but spaces, come before it in the chapter's body.
 */
data class PageInView(
    val href: Url,
    val start: Double,
    val end: Double,
    val scrolls: Boolean,
    val firstLetter: Int? = null,
) {
    /**
     * About how far through the chapter's text the page starts. Turning pages, a chapter is laid
     * out in pages of the same width, the last only partly filled, by half on average; so each page
     * holds a little more of the text than its share of the width.
     */
    val textFraction: Double
        get() = if (scrolls) start else start / (1 - (end - start) / 2)
}

/**
 * Where read-aloud starts for [page], as a place in [publication] Readium's speech reader can start
 * at: the paragraph that holds the start of the page. Readium's speech reader starts only at the
 * beginning of a paragraph, so a page that starts part-way through one is read from where it began,
 * on the page before. When the page can't say where it starts, the paragraph is found by counting
 * the chapter's text, which puts it on the page or about a page either side. Null if the chapter
 * can't be found.
 */
internal suspend fun startOf(publication: Publication, page: PageInView): Locator? {
    val link = publication.linkWithHref(page.href) ?: return null
    val html =
        withContext(Dispatchers.IO) {
            val resource = publication.get(link) ?: return@withContext null
            try {
                resource.read().getOrElse { null }?.toString(Charsets.UTF_8)
            } finally {
                resource.close()
            }
        }
    val paragraph = html?.let {
        page.firstLetter?.let { letter -> paragraphHolding(it, letter) }
            ?: paragraphAt(it, page.textFraction)
    }
    return publication
        .locatorFromLink(link)
        ?.copy(
            locations =
                Locator.Locations(
                    progression = page.start,
                    otherLocations = paragraph?.let { mapOf(CSS_SELECTOR to it) }.orEmpty(),
                )
        )
}

/**
 * The paragraph of a chapter's [html] that holds its text's [letter]th letter, counting anything
 * but spaces from the start of its body, as a CSS selector; null if the text is shorter than that.
 * A paragraph is a block, such as a paragraph, heading or list item, that the text is directly in.
 */
internal fun paragraphHolding(html: String, letter: Int): String? {
    val body = Jsoup.parse(html).body()
    var letters = 0
    val text =
        body.nodeStream(TextNode::class.java).asSequence().firstOrNull {
            letters += it.wholeText.count { char -> !char.isWhitespace() }
            letters > letter
        }
    return text?.let { blockOf(it, body).cssSelector() }
}

/**
 * The paragraph of a chapter's [html] that holds the text [fraction] of the way down it, as a CSS
 * selector; null if the chapter has no text. Text counts as Readium's speech reader reads it: in
 * blocks, such as paragraphs, headings and list items, each the one a text is directly in. Each
 * block takes the room of its letters and some more, as a page shows it.
 */
internal fun paragraphAt(html: String, fraction: Double): String? {
    val blocks = textBlocks(html)
    val target = fraction.coerceIn(0.0, 1.0) * blocks.sumOf { it.room }
    var before = 0
    for (block in blocks) {
        before += block.room
        if (before > target) return block.element.cssSelector()
    }
    return blocks.lastOrNull()?.element?.cssSelector()
}

/** A block of a chapter, with how many letters of text are directly in it. */
private class TextBlock(val element: Element, var length: Int) {
    /** About the room the block takes on a page, in letters. */
    val room: Int
        get() = length + BLOCK_ROOM
}

/**
 * The blocks of [html] that have text directly in them, in order, a block broken by another twice.
 */
private fun textBlocks(html: String): List<TextBlock> {
    val body = Jsoup.parse(html).body()
    val blocks = mutableListOf<TextBlock>()
    for (text in body.nodeStream(TextNode::class.java).asSequence().filterNot { it.isBlank }) {
        val block = blockOf(text, body)
        val length = text.text().trim().length
        val last = blocks.lastOrNull()
        if (last?.element === block) last.length += length else blocks += TextBlock(block, length)
    }
    return blocks
}

/** The block [node] is directly in, as Readium's speech reader reads it: the [body] if no other. */
private fun blockOf(node: TextNode, body: Element): Element =
    generateSequence(node.parent()) { it.parent() }.firstOrNull { it.isBlock } ?: body

/**
 * About the room each block takes on a page besides its letters, in letters: the rest of its last
 * line and the space after it. Counting letters alone starts a page of dialogue's short lines pages
 * early; this was measured on a phone at the usual text size, some forty letters to a line, where
 * it starts at the paragraph holding the top of the page or the one before.
 */
private const val BLOCK_ROOM = 50

/**
 * The key of a locator's CSS selector: the paragraph Readium's speech reader starts at, or reads.
 */
internal const val CSS_SELECTOR = "cssSelector"
