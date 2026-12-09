@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.speech

import android.util.Log
import android.util.LruCache
import io.github.frankgrobbelaar.kendai.books.PageBox
import io.github.frankgrobbelaar.kendai.books.PdfPageText
import io.github.frankgrobbelaar.kendai.books.PdfText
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

/**
 * The sentence of a PDF being read aloud: its [page], counting from 0, and where it's drawn there,
 * a box for each line it's on; none if it can't be found on the page, which is followed all the
 * same.
 */
data class PdfSentence(val page: Int, val boxes: List<PageBox>)

/**
 * A PDF as read-aloud reads it: a [publication] whose reading order is the PDF's pages, each an
 * XHTML page of its paragraphs ([pageXhtml]), made only once it's read. Readium's speech reader
 * then reads the PDF as it reads a book, splitting its text into sentences and saying where each
 * one is, so kendai's read-aloud reads it as it reads a book ([ReadAloud]): its voices, its
 * controls and its notification, where [title] names it. Made in memory, a page at a time, the
 * publication is the simplest way there: an EPUB made of the whole PDF, as the library converts
 * one, would take as long as that before the first word, and only a page made from that page's text
 * says which page each sentence is on.
 */
internal class SpokenPdf(private val pdf: PdfText, title: String) {
    private val paragraphs = PageParagraphs(pdf)
    private val pages: List<Url> = List(pdf.pageCount) { checkNotNull(Url("page-${it + 1}.xhtml")) }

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

    /** Page [index], counting from 0, as a page on the screen, to start reading at its top. */
    fun pageInView(index: Int): PageInView =
        PageInView(href = pages[index], start = 0.0, end = 1.0, scrolls = false)

    /**
     * Where [sentence], the one Readium's speech reader is reading, is in the PDF: its page, and
     * where it's drawn there. Null if it's not on one of the PDF's pages.
     */
    suspend fun sentenceOn(sentence: Locator): PdfSentence? {
        val page = pages.indexOf(sentence.href.removeFragment()).takeIf { it >= 0 } ?: return null
        val spoken = SpokenPage(paragraphs.on(page))
        val said =
            sentence.text.highlight?.let { highlight ->
                val paragraph = sentence.locations.cssSelector?.removePrefix("#$ID")?.toIntOrNull()
                spoken.rangeOf(paragraph, sentence.text.before.orEmpty(), highlight)
            }
        val boxes = said?.let { range ->
            readPage(pdf, page) { text ->
                drawnRange(spoken.text, range, text.text)?.let {
                    text.boxesOf(listOf(it)).single()
                }
            }
        }
        return PdfSentence(page, boxes.orEmpty())
    }

    /** The PDF's pages as Readium reads them: each made as it's read. */
    private inner class Pages : Container<Resource> {
        override val entries: Set<Url> = pages.toSet()

        override fun get(url: Url): Resource? {
            val page = pages.indexOf(url).takeIf { it >= 0 } ?: return null
            return StringResource { Try.success(pageXhtml(paragraphs.on(page))) }
        }

        // The PDF is the reader's to close.
        override fun close() = Unit
    }
}

/**
 * A PDF page's [paragraphs] as the XHTML Readium's speech reader reads: each a paragraph whose id
 * is "p" and its place on the page, from "p0", so a sentence's locator says which one it's in.
 * Readium unescapes the text it reads once more than an XML parser does, so ampersands are escaped
 * twice, and it reads the text as it is.
 */
internal fun pageXhtml(paragraphs: List<String>): String = buildString {
    append("""<?xml version="1.0" encoding="utf-8"?>""")
    append("""<html xmlns="http://www.w3.org/1999/xhtml"><head><title></title></head><body>""")
    paragraphs.forEachIndexed { i, text ->
        append("""<p id="$ID$i">""").append(escape(text).replace("&", "&amp;")).append("</p>")
    }
    append("</body></html>")
}

/**
 * A PDF's paragraphs and headings, page by page, as read-aloud reads them: as the PDF converter
 * finds them ([PdfParagraphs]), but one that carries on over a page is split where the page ends,
 * so each sentence read is on one page. A page's are found with the pages around it, as a running
 * head or foot is told by coming back page after page, and the text's size and spacing by most of
 * its lines. A page without text, as a scan, a picture or a blank page is, has none. They're kept
 * for the pages read lately, as a page is read again to start reading at it, and to find each
 * sentence on it.
 */
internal class PageParagraphs(private val pdf: PdfText) {
    private val turns = Mutex()
    private val lines = LruCache<Int, List<PdfLine>>(KEPT_LINES)
    private val paragraphs = LruCache<Int, List<String>>(KEPT_PAGES)

    /** Page [index]'s paragraphs and headings, in reading order. */
    suspend fun on(index: Int): List<String> = turns.withLock {
        paragraphs[index] ?: find(index).also { paragraphs.put(index, it) }
    }

    private suspend fun find(index: Int): List<String> {
        if (linesOf(index).isEmpty()) return emptyList()
        val around = pagesAround(index, pdf.pageCount)
        val pages = around.map { linesOf(it) }
        return withContext(Dispatchers.Default) {
            PdfParagraphs(pages, acrossPages = false, shows = { false })
                .parts
                .filterIsInstance<PdfPart.Text>()
                .filter { it.page == index - around.first }
                .map { readable(it.text) }
                .filter { it.isNotBlank() }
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
         * each run of spaces, tabs and line breaks.
         */
        fun readable(text: String): String =
            text.filter { it.isAllowedInXml() && it !in UNSEEN }.replace(SPACES, " ").trim()

        val SPACES = Regex("[ \t\r\n]+")

        const val UNSEEN = "\u200B\u00AD"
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

/** What a paragraph's id starts with, before its place on its page. */
private const val ID = "p"

private const val TAG = "SpokenPdf"
