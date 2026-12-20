package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.convert.PdfLine
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Where something is drawn on a page, as shares of the page's width and height from its top left
 * corner.
 */
data class PageBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    /** Whether [other] is on this box's line: they share at least half the shorter one's height. */
    fun sharesLineWith(other: PageBox): Boolean =
        min(bottom, other.bottom) - max(top, other.top) >=
            min(bottom - top, other.bottom - other.top) / 2

    /** Whether the spot [x], [y], as shares of the page, is in this box. */
    fun contains(x: Float, y: Float): Boolean = x in left..right && y in top..bottom

    /** The box around this one and [other]. */
    fun union(other: PageBox) =
        PageBox(
            min(left, other.left),
            min(top, other.top),
            max(right, other.right),
            max(bottom, other.bottom),
        )
}

/**
 * [boxes], where some words are drawn in reading order, as one box for each line they're on. PDFium
 * gives a box for each run of letters it draws at once, which can be a letter or two, and a mark
 * drawn box by box shows its seams.
 */
internal fun linesOf(boxes: List<PageBox>): List<PageBox> {
    val lines = mutableListOf<PageBox>()
    for (box in boxes) {
        val line = lines.lastOrNull()
        if (line != null && line.sharesLineWith(box)) {
            lines[lines.lastIndex] = line.union(box)
        } else {
            lines += box
        }
    }
    return lines
}

/**
 * Words found on a PDF's [page], counting from 0, [at] that many letters into its text as search
 * reads it, which are [pageRange] of the page's own text, shown as [snippet]. Where they're drawn
 * is read once the reader goes to them, so a search needs nothing of PDFium but the text.
 */
data class PdfFound(val page: Int, val at: Int, val pageRange: IntRange, val snippet: Snippet)

/** A PDF page's [text], as PDFium reads it, while the page is open. */
internal interface PdfPageText {
    val text: String

    /** The page's lines, as the PDF converter reads them. */
    val lines: List<PdfLine>

    /** Where each of [ranges] of the [text] is drawn on the page: a box for each line it's on. */
    fun boxesOf(ranges: List<IntRange>): List<List<PageBox>>

    /**
     * The page's text with where each of its letters is drawn, for words to be selected on it; null
     * if it has no text.
     */
    val drawnText: DrawnText?

    /** The page's links, in the order the PDF has them. */
    val links: List<PageLink>
}

/** A PDF's text, read a page at a time. */
internal interface PdfText {
    val pageCount: Int

    /**
     * Reads page [index]'s text with [read] while the page is open, away from the main thread; null
     * once the PDF is closed. A page PDFium can't open throws an [java.io.IOException].
     */
    suspend fun <T> readText(index: Int, read: (PdfPageText) -> T): T?

    /**
     * Where on page [to] the link [index] on page [from], as PDFium lists a page's links, goes, as
     * the page is drawn; null if the link says only the page.
     */
    suspend fun spotOf(from: Int, index: Int, to: Int): PageSpot? = null

    /**
     * A page with links to other pages is shown, so where they go may soon be asked ([spotOf]): the
     * PDF is made ready to say, in the background.
     */
    fun readyLinks() = Unit

    /**
     * Kendai's gone into the background: what was made ready to say where links go ([readyLinks])
     * is let go, as Android may want the memory, and made ready again as it's next wanted.
     */
    fun releaseLinks() = Unit
}

/**
 * Finds words in a [pdf]'s text, a page at a time, whatever their case or accents, as [locale]'s
 * language compares letters. Words are found across lines as if the lines ran on, and a word broken
 * across two lines is found whole ([searchTextOf]).
 *
 * Reading a page's text is most of a search's work, and PDFium does one thing at a time, so each
 * page's text is kept once it's read, for the searches after: they don't wait for PDFium. Up to
 * [mostKept] letters are kept, the pages read first, as a long PDF's text could fill the memory.
 */
internal class PdfSearch(
    private val pdf: PdfText,
    private val locale: Locale = Locale.getDefault(),
    private val mostKept: Int = MOST_KEPT,
) {
    private val kept = ConcurrentHashMap<Int, String>()
    private val keptLetters = AtomicInteger()

    /**
     * Looks for [words], which mustn't be blank, from the first page to the last, stopping once it
     * has found [most], or the PDF is closed. A page PDFium can't open stops it with an
     * [java.io.IOException].
     */
    fun find(words: String, most: Int = BookSearch.MOST_FOUND): Flow<Searched<PdfFound>> = flow {
        val pages = pdf.pageCount
        var left = most
        for (page in 0 until pages) {
            val text = textOf(page) ?: return@flow
            // One more than are wanted says whether there are more.
            val found = findOn(page, text, words, left + 1)
            val full = found.size > left
            emit(Searched(found.take(left), (page + 1f) / pages, full))
            if (full) return@flow
            left -= found.size
        }
    }

    /** Page [page]'s text, kept or read now; null once the PDF is closed. */
    private suspend fun textOf(page: Int): String? =
        kept[page] ?: pdf.readText(page) { it.text }?.also { keep(page, it) }

    private fun keep(page: Int, text: String) {
        // Two searches can read the same page: one stopped, finishing it, and the one after.
        if (keptLetters.get() + text.length <= mostKept && kept.putIfAbsent(page, text) == null) {
            keptLetters.addAndGet(text.length)
        }
    }

    private fun findOn(page: Int, text: String, words: String, most: Int): List<PdfFound> {
        val searched = searchTextOf(text)
        return rangesOf(words, searched.text, locale, most).map { range ->
            PdfFound(page, range.first, searched.pageRange(range), snippetOf(searched.text, range))
        }
    }

    private companion object {
        /**
         * The most letters of a PDF's text kept: some 8 MB at most, which holds a 650-page guide of
         * small type, dense with words, or many more pages of a usual book.
         */
        const val MOST_KEPT = 4_000_000
    }
}

/**
 * A PDF page's [text] as search reads it, which knows where in the page's own text each of its
 * letters was.
 */
internal class SearchText(val text: String, private val from: IntArray) {
    /** The part of the page's own text that [range] of [text] was. */
    fun pageRange(range: IntRange): IntRange = from[range.first]..from[range.last]
}

/**
 * [page]'s text as search reads it: each run of spaces and line breaks one space, as words run on
 * from one line to the next, and a word broken across two lines whole again. Where a line ends with
 * a hyphen after a letter, the next runs on without a space; the hyphen goes too if it's a soft
 * one, as PDFium can spell it, or the next line starts with a small letter, as when a word is
 * split, and stays otherwise, as in "1990-2000" or "Jean-Pierre". A word that has a hyphen of its
 * own and is split there is found without it, as pdf.js finds it.
 */
internal fun searchTextOf(page: CharSequence): SearchText {
    val text = StringBuilder(page.length)
    val from = IntArray(page.length)
    fun keep(letter: Char, at: Int) {
        from[text.length] = at
        text.append(letter)
    }
    var at = 0
    while (at < page.length) {
        val letter = page[at]
        val wordBroken = letter in HYPHENS && page.getOrNull(at - 1)?.isLetterOrDigit() == true
        val nextLine = if (wordBroken) nextLineAfter(page, at + 1) else NO_LINE
        when {
            nextLine != NO_LINE -> {
                val split =
                    letter in SOFT_HYPHENS || page.getOrNull(nextLine)?.isLowerCase() == true
                if (!split) keep(letter, at)
                at = nextLine
            }
            letter in SOFT_HYPHENS || letter == NOTHING -> at++
            letter.isWhitespace() -> {
                if (text.isNotEmpty() && text.last() != ' ') keep(' ', at)
                at++
            }
            else -> keep(letter, at++)
        }
    }
    return SearchText(text.toString(), from)
}

/**
 * Where the next line starts, after its leading spaces, if the line ends at [at], after any spaces;
 * [NO_LINE] if it doesn't end there.
 */
private fun nextLineAfter(page: CharSequence, at: Int): Int {
    var next = at
    while (next < page.length && page[next].isWhitespace() && page[next] !in LINE_BREAKS) next++
    if (next == page.length || page[next] !in LINE_BREAKS) return NO_LINE
    while (next < page.length && page[next].isWhitespace()) next++
    return next
}

private const val NO_LINE = -1
private const val LINE_BREAKS = "\r\n"

/**
 * Hyphens that only show where a word is split: Unicode's soft hyphen, and character 2, which is
 * how PDFium spells one at the end of a line.
 */
private val SOFT_HYPHENS = setOf('\u00AD', '\u0002')

/** Hyphens a line can end with: a hyphen-minus, Unicode's own hyphen, and the soft ones. */
private val HYPHENS = SOFT_HYPHENS + setOf('-', '\u2010')

/** A letter PDFium couldn't spell, which [PdfiumText] reads as this. */
private const val NOTHING = '\u0000'
