@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.speech

import android.util.Log
import android.util.LruCache
import io.github.frankgrobbelaar.kendai.books.PageBox
import io.github.frankgrobbelaar.kendai.books.PdfFound
import io.github.frankgrobbelaar.kendai.books.PdfPageText
import io.github.frankgrobbelaar.kendai.books.PdfText
import io.github.frankgrobbelaar.kendai.books.searchTextOf
import io.github.frankgrobbelaar.kendai.convert.PdfLine
import io.github.frankgrobbelaar.kendai.convert.PdfParagraphs
import io.github.frankgrobbelaar.kendai.convert.PdfPart
import io.github.frankgrobbelaar.kendai.convert.escape
import io.github.frankgrobbelaar.kendai.convert.isAllowedInXml
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.LocalizedString
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Manifest
import org.readium.r2.shared.publication.Metadata
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.html.cssSelector
import org.readium.r2.shared.publication.services.content.DefaultContentService
import org.readium.r2.shared.publication.services.content.iterators.HtmlResourceContentIterator
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.data.Container
import org.readium.r2.shared.util.mediatype.MediaType
import org.readium.r2.shared.util.resource.Resource
import org.readium.r2.shared.util.resource.StringResource
import org.readium.r2.shared.util.tokenizer.DefaultTextContentTokenizer
import org.readium.r2.shared.util.tokenizer.TextUnit

/**
 * The sentence of a PDF being read aloud: its [page], counting from 0, its [index] among the page's
 * sentences, from 0, and where it's drawn there, a box for each line it's on; none if it can't be
 * found on the page, which is followed all the same.
 */
data class PdfSentence(val page: Int, val index: Int, val boxes: List<PageBox>)

/**
 * A PDF as read-aloud reads it: a [publication] whose reading order is the PDF's pages, each an
 * XHTML page of its sentences ([pageXhtml]), made only once it's read. Readium's speech reader then
 * reads the PDF as it reads a book, saying where each sentence is, so kendai's read-aloud reads it
 * as it reads a book ([ReadAloud]): its voices, its controls and its notification, where [title]
 * names it. Made in memory, a page at a time, the publication is the simplest way there: an EPUB
 * made of the whole PDF, as the library converts one, would take as long as that before the first
 * word, and only a page made from that page's text says which page each sentence is on.
 *
 * Each sentence is a paragraph of the page's XHTML, as Readium's speech reader starts only at a
 * paragraph: so it can start at any sentence, as Back does, and the reader knows the sentence it
 * reads first, which it doesn't say it reads. Each start and each jump is a turn ([newTurn]), and a
 * sentence's id says the turn its page was read in: the speech reader can say where it read on to
 * after it was sent somewhere else, so a sentence from an earlier turn isn't found ([sentenceOn]).
 *
 * A PDF can have long runs of pages without text, as a scan or a book's photographs do, and the
 * speech reader reads page after page looking for text, each through PDFium, even back from where
 * it starts, before it reads a word. So reading starts only within [MOST_EMPTY_PAGES] pages of
 * where it's asked to; the speech reader looks back as far as that at most; and once reading stops,
 * every page is empty at once, so a speech reader still starting gives up straight away.
 */
internal class SpokenPdf(private val pdf: PdfText, title: String) {
    private val spokenPages = SpokenPages(pdf)
    private val pages: List<Url> = List(pdf.pageCount) { checkNotNull(Url("page-${it + 1}.xhtml")) }

    /** Whether reading stopped: every page is empty then. */
    @Volatile private var stopped = false

    /** The first page the speech reader reads: those before it are empty. */
    @Volatile private var firstRead = 0

    /** How many times reading started or jumped, which each page read since says ([newTurn]). */
    @Volatile private var turn = 0

    val publication =
        Publication(
            manifest =
                Manifest(
                    metadata = Metadata(localizedTitle = LocalizedString(title)),
                    readingOrder = pages.map { Link(it, mediaType = MediaType.XHTML) },
                ),
            container = Pages(),
            servicesBuilder =
                Publication.ServicesBuilder(
                    content =
                        DefaultContentService.createFactory(
                            listOf(HtmlResourceContentIterator.Factory())
                        )
                ),
        )

    /**
     * The sentence reading starts at for [sentence] of page [index], both counting from 0: that
     * one, or the first on the first page after it that has any, the [MOST_EMPTY_PAGES]th at most.
     * Null if there's none, as in a scanned PDF.
     */
    suspend fun startAt(index: Int, sentence: Int = 0): PdfSentence? {
        for (page in index until minOf(pdf.pageCount, index + MOST_EMPTY_PAGES)) {
            val spoken = spokenPages.on(page)
            val first = if (page == index) sentence else 0
            if (first in spoken.sentences.indices) {
                return PdfSentence(
                    page,
                    first,
                    boxesOf(page, spoken, spoken.rangeOfSentence(first)),
                )
            }
        }
        return null
    }

    /**
     * The sentence reading starts at for words [found] on a page: the first of the paragraph that
     * holds them, or the page's first if they aren't read aloud, as in a running head.
     */
    suspend fun startAt(found: PdfFound): PdfSentence? {
        val spoken = spokenPages.on(found.page)
        val said =
            readPage(pdf, found.page) { text ->
                val words = found.at until found.at + found.snippet.words.length
                saidRange(text.text, searchTextOf(text.text).pageRange(words), spoken.text)
            }
        return startAt(found.page, said?.let { spoken.paragraphStartAt(it.first) } ?: 0)
    }

    /**
     * Reading starts, or the reader jumps: a sentence the speech reader read before isn't found any
     * more ([sentenceOn]), even one being found now.
     */
    fun newTurn() {
        turn++
    }

    /**
     * Where the speech reader starts to read [sentence], in this turn. It finds the pages more than
     * [MOST_EMPTY_PAGES] before it empty, so it doesn't look back through a long run of pages
     * without text, a page at a time, before it starts.
     */
    fun readFrom(sentence: PdfSentence): Locator {
        firstRead = sentence.page - MOST_EMPTY_PAGES
        stopped = false
        return Locator(
            href = pages[sentence.page],
            mediaType = MediaType.XHTML,
            locations =
                Locator.Locations(
                    otherLocations = mapOf(CSS_SELECTOR to "#${idOf(turn, sentence.index)}")
                ),
        )
    }

    /** Reading stopped: every page is empty, so a speech reader still starting gives up at once. */
    fun stopReading() {
        stopped = true
    }

    /**
     * Where [sentence], the one Readium's speech reader is reading, is in the PDF: its page, and
     * where it's drawn there. Null if it's not one of the PDF's sentences, or it's from an earlier
     * turn than the one reading is in once it's found.
     */
    suspend fun sentenceOn(sentence: Locator): PdfSentence? {
        val page = pages.indexOf(sentence.href.removeFragment()).takeIf { it >= 0 } ?: return null
        val id = sentence.locations.cssSelector?.let(SENTENCE_ID::matchEntire) ?: return null
        val (readIn, index) = id.destructured.toList().map(String::toInt)
        val spoken = spokenPages.on(page)
        val said =
            sentence.text.highlight?.let { highlight ->
                spoken.rangeOf(index, sentence.text.before.orEmpty(), highlight)
            }
        val found =
            PdfSentence(
                page = page,
                index = said?.let { spoken.sentenceAt(it.first) } ?: index,
                boxes = said?.let { boxesOf(page, spoken, it) }.orEmpty(),
            )
        // Looked at last, as reading can start again or jump while the page is read.
        return found.takeIf { readIn == turn }
    }

    /** Where [said], a range of [spoken], page [index]'s text read aloud, is drawn on the page. */
    private suspend fun boxesOf(index: Int, spoken: SpokenPage, said: IntRange): List<PageBox> =
        readPage(pdf, index) { text ->
                drawnRange(spoken.text, said, text.text)?.let { text.boxesOf(listOf(it)).single() }
            }
            .orEmpty()

    /** The PDF's pages as Readium reads them: each made as it's read. */
    private inner class Pages : Container<Resource> {
        override val entries: Set<Url> = pages.toSet()

        override fun get(url: Url): Resource? {
            val page = pages.indexOf(url).takeIf { it >= 0 } ?: return null
            return StringResource {
                val readIn = turn
                val read = !stopped && page >= firstRead
                val sentences = if (read) spokenPages.on(page).sentences else emptyList()
                Try.success(pageXhtml(sentences, readIn))
            }
        }

        // The PDF is the reader's to close.
        override fun close() = Unit
    }

    companion object {
        /**
         * The most pages read-aloud looks through for text, from where it starts: a book's
         * photographs take 8 or 16 pages, with a blank page or two around them, and a scanned PDF
         * has none in any of them.
         */
        const val MOST_EMPTY_PAGES = 20
    }
}

/**
 * A PDF page's [sentences] as the XHTML Readium's speech reader reads, the page read in [turn]:
 * each a paragraph whose id says the turn and its place on the page ([idOf]), so a sentence's
 * locator says which one it is. Readium unescapes the text it reads once more than an XML parser
 * does, so ampersands are escaped twice, and it reads the text as it is.
 */
internal fun pageXhtml(sentences: List<String>, turn: Int): String = buildString {
    append("""<?xml version="1.0" encoding="utf-8"?>""")
    append("""<html xmlns="http://www.w3.org/1999/xhtml"><head><title></title></head><body>""")
    sentences.forEachIndexed { i, text ->
        append("""<p id="${idOf(turn, i)}">""")
        append(escape(text).replace("&", "&amp;")).append("</p>")
    }
    append("</body></html>")
}

/** The id of [sentence] of a page read in [turn], both counting from 0: "t2s0", for one. */
private fun idOf(turn: Int, sentence: Int) = "t${turn}s$sentence"

/** A sentence's id as a CSS selector names it: its turn, then its place on its page ([idOf]). */
private val SENTENCE_ID = Regex("#t(\\d+)s(\\d+)")

/**
 * A PDF's pages as read-aloud reads them ([SpokenPage]): their paragraphs and headings as the PDF
 * converter finds them ([PdfParagraphs]), but one that carries on over a page split where the page
 * ends, so each sentence read is on one page, and each split into sentences as Readium's speech
 * reader splits them. A page's are found with the pages around it, as a running head or foot is
 * told by coming back page after page, and the text's size and spacing by most of its lines. A page
 * without text, as a scan, a picture or a blank page is, has none. They're kept for the pages read
 * lately, as a page is read again to start reading at it, and to find each sentence on it.
 */
internal class SpokenPages(private val pdf: PdfText) {
    private val turns = Mutex()
    private val lines = LruCache<Int, List<PdfLine>>(KEPT_LINES)
    private val pages = LruCache<Int, SpokenPage>(KEPT_PAGES)

    /** Page [index]'s sentences, in reading order. */
    suspend fun on(index: Int): SpokenPage = turns.withLock {
        pages[index] ?: find(index).also { pages.put(index, it) }
    }

    private suspend fun find(index: Int): SpokenPage {
        if (linesOf(index).isEmpty()) return SpokenPage(emptyList())
        val around = pagesAround(index, pdf.pageCount)
        val pages = around.map { linesOf(it) }
        return withContext(Dispatchers.Default) {
            val sentences = DefaultTextContentTokenizer(TextUnit.Sentence, language = null)
            val paragraphs =
                PdfParagraphs(pages, acrossPages = false, shows = { false })
                    .parts
                    .filterIsInstance<PdfPart.Text>()
                    .filter { it.page == index - around.first }
                    .map { part ->
                        val text = readable(part.text)
                        sentences.tokenize(text).map(text::substring)
                    }
            SpokenPage(paragraphs.filter { it.isNotEmpty() })
        }
    }

    /** Page [index]'s lines; none once the PDF is closed, or if PDFium can't open the page. */
    private suspend fun linesOf(index: Int): List<PdfLine> {
        val kept = lines[index]
        if (kept != null) return kept
        val read = readPage(pdf, index) { it.lines }
        if (read != null) lines.put(index, read)
        return read.orEmpty()
    }

    private companion object {
        /** How many pages each side of a page its paragraphs are found with. */
        const val AROUND = 3
        const val KEPT_LINES = 2 * AROUND + 10
        const val KEPT_PAGES = 8

        /**
         * The pages page [index] is read with: [AROUND] each side of it, or as many as there are,
         * moved along at the PDF's start and end, of [count] pages.
         */
        fun pagesAround(index: Int, count: Int): IntRange {
            val first = (index - AROUND).coerceIn(0, (count - 2 * AROUND - 1).coerceAtLeast(0))
            return first..minOf(count - 1, first + 2 * AROUND)
        }

        /**
         * [text] as Readium's speech reader reads it, so a sentence it reads is found in it:
         * without what XML can't hold, zero-width spaces or soft hyphens, and with one space for
         * each run of spaces, tabs and line breaks. Half of a letter outside Unicode's first plane,
         * on its own as a broken glyph's can be, goes too: Readium would read it as a question
         * mark, which ends a sentence.
         */
        fun readable(text: String): String = buildString {
            text.codePoints().forEach { code ->
                if (isAllowedInXml(code) && code !in UNSEEN) appendCodePoint(code)
            }
        }
            .replace(SPACES, " ")
            .trim()

        val SPACES = Regex("[ \t\r\n]+")

        /** A zero-width space and a soft hyphen. */
        val UNSEEN = intArrayOf(0x200B, 0xAD)
    }
}

/**
 * Reads page [index] of [pdf] with [read]; null once the PDF is closed, or if PDFium can't open the
 * page, which then has nothing to read aloud, as the reader shows it broken.
 */
private suspend fun <T> readPage(pdf: PdfText, index: Int, read: (PdfPageText) -> T): T? =
    try {
        pdf.readText(index, read)
    } catch (e: IOException) {
        Log.w(TAG, "Page ${index + 1} can't be read aloud", e)
        null
    }

private const val TAG = "SpokenPdf"
