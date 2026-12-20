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
import kotlin.math.abs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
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
import org.readium.r2.shared.publication.services.content.Content
import org.readium.r2.shared.publication.services.content.ContentService
import org.readium.r2.shared.publication.services.content.DefaultContentService
import org.readium.r2.shared.publication.services.content.iterators.HtmlResourceContentIterator
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.data.Container
import org.readium.r2.shared.util.mediatype.MediaType
import org.readium.r2.shared.util.resource.Resource
import org.readium.r2.shared.util.resource.StringResource

/**
 * The sentence of a PDF being read aloud: its [page], counting from 0, its [index] among the page's
 * sentences, from 0, and where it's drawn there, a box for each line it's on; none if it can't be
 * found on the page, which is followed all the same.
 */
data class PdfSentence(val page: Int, val index: Int, val boxes: List<PageBox>)

/**
 * A PDF as read-aloud reads it: a [publication] whose reading order is the PDF's pages, in parts of
 * XHTML holding their sentences ([partXhtml]), each made only once it's read. Readium's speech
 * reader then reads the PDF as it reads a book, saying where each sentence is, so kendai's
 * read-aloud reads it as it reads a book ([ReadAloud]): its voices, its controls and its
 * notification, where [title] names it. Made in memory, a part at a time, the publication is the
 * simplest way there: an EPUB made of the whole PDF, as the library converts one, would take as
 * long as that before the first word, and only pages made from the PDF's own text say which page
 * each sentence is on.
 *
 * For each word it says, the speech reader finds the part it's in by going through the parts from
 * the first, on the main thread, and it reads a part whole before it goes on into it, the voice
 * waiting meanwhile. So a PDF is read in [PARTS] parts, or in parts of [MOST_PART_PAGES] pages if
 * it's longer, and as each part is first read, the pages after it are read in the background:
 * through parts without text, which it goes through before it says the sentence before them, to the
 * next part with text.
 *
 * Each sentence is a paragraph of its part, as Readium's speech reader starts only at a paragraph,
 * whose id says its page and its place there: so reading can start at any sentence, as Back does,
 * and the reader knows the sentence it reads first, which the speech reader doesn't say it reads.
 * Each start and each jump is a turn ([newTurn]), from which the speech reader reads the pages
 * afresh, every sentence's id saying that turn: the speech reader can say where it read on to after
 * it was sent somewhere else, so a sentence from an earlier turn isn't found ([sentenceOn]).
 *
 * A PDF can have long runs of pages without text, as a scan or a book's photographs do, and the
 * speech reader reads page after page looking for text, each through PDFium, even back from where
 * it starts, before it reads a word. So reading starts only within [MOST_EMPTY_PAGES] pages of
 * where it's asked to; the speech reader looks back as far as that at most, and reads on as far as
 * that past the last page with text before it gives up ([gaveUpAfter]); and once reading stops,
 * every page is empty at once, so a speech reader still starting gives up straight away.
 */
internal class SpokenPdf(
    private val pdf: PdfText,
    title: String,
    private val compute: CoroutineDispatcher = Dispatchers.Default,
) : KnownSentences<PdfSentence> {
    /** How many of the PDF's pages each part holds. */
    private val partSize = ((pdf.pageCount + PARTS - 1) / PARTS).coerceIn(1, MOST_PART_PAGES)

    private val parts: List<Url> =
        List((pdf.pageCount + partSize - 1) / partSize) {
            checkNotNull(Url("part-${it + 1}.xhtml"))
        }

    /**
     * The pages found lately: the part's being read, and those read ahead after it, as many pages
     * without text as reading looks through and the part with text after them.
     */
    private val spokenPages = SpokenPages(pdf, kept = 2 * partSize + MOST_EMPTY_PAGES, compute)

    /** Whether reading stopped: every page is empty then. */
    @Volatile private var stopped = false

    /** How many times reading started, jumped or stopped ([newTurn]). */
    @Volatile private var turn = 0

    /** The last turn in which reading gave up looking for text, and where ([gaveUpAfter]). */
    @Volatile private var gaveUp: GaveUp? = null

    /** Where the pages of the part after the one being read are read ahead ([Parts]). */
    private val background = CoroutineScope(SupervisorJob() + compute)

    /** The pages being read ahead, if they are. */
    @Volatile private var readingAhead: Job? = null

    val publication =
        Publication(
            manifest =
                Manifest(
                    metadata = Metadata(localizedTitle = LocalizedString(title)),
                    readingOrder = parts.map { Link(it, mediaType = MediaType.XHTML) },
                ),
            container = Parts(from = null),
            servicesBuilder = Publication.ServicesBuilder(content = { Starts(it) }),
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
                return PdfSentence(page, first, boxesOf(page, spoken.rangeOfSentence(first)))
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
            spokenPages.lettersOn(found.page)?.let { letters ->
                withContext(compute) {
                    val words = found.at until found.at + found.snippet.words.length
                    val drawn = searchTextOf(letters.drawn.source).pageRange(words)
                    saidRange(letters.drawn, drawn, letters.said)
                }
            }
        return startAt(found.page, said?.let { spoken.paragraphStartAt(it.first) } ?: 0)
    }

    /**
     * The sentence [by] sentences on from [sentence], or back for less than none, as the speech
     * reader skips them, through as many as [MOST_EMPTY_PAGES] pages without text at a time; as far
     * as it gets, if the PDF's text starts or ends sooner.
     */
    override suspend fun sentenceFrom(sentence: PdfSentence, by: Int): PdfSentence {
        var at = sentence
        repeat(abs(by)) {
            at = (if (by < 0) sentenceBefore(at) else startAt(at.page, at.index + 1)) ?: return at
        }
        return at
    }

    /** The sentence before [sentence]: on its page, or the last on a page before it with text. */
    private suspend fun sentenceBefore(sentence: PdfSentence): PdfSentence? {
        if (sentence.index > 0) return startAt(sentence.page, sentence.index - 1)
        val before = sentence.page - 1 downTo maxOf(0, sentence.page - MOST_EMPTY_PAGES)
        val page = before.firstOrNull { spokenPages.on(it).sentences.isNotEmpty() } ?: return null
        return startAt(page, spokenPages.on(page).sentences.lastIndex)
    }

    /**
     * Reading starts, or the reader jumps: a sentence the speech reader read before isn't found any
     * more ([sentenceOn]), even one being found now, and pages read ahead for it aren't any more.
     */
    fun newTurn() {
        turn++
        readingAhead?.cancel()
    }

    /**
     * Where the speech reader starts to read [sentence], in this turn. It finds the pages more than
     * [MOST_EMPTY_PAGES] before it empty, so it doesn't look back through a long run of pages
     * without text, a page at a time, before it starts.
     */
    override fun readFrom(sentence: PdfSentence): Locator {
        stopped = false
        return Locator(
            href = parts[partOf(sentence.page)],
            mediaType = MediaType.XHTML,
            locations =
                Locator.Locations(
                    otherLocations =
                        mapOf(
                            CSS_SELECTOR to "#${SentenceId(turn, sentence.page, sentence.index).id}"
                        )
                ),
        )
    }

    /**
     * The page reading gave up after, since it last started or jumped, as the [MOST_EMPTY_PAGES]
     * pages after it have no text, so it ends there; null if it hasn't.
     */
    fun gaveUpAfter(): Int? = gaveUp?.takeIf { it.turn == turn }?.after

    /**
     * Whether the PDF has text to read after the pages without text that reading gave up in after
     * page [index] ([gaveUpAfter]), as reading finds it: a page's number, its running head and its
     * tiny print aren't. It's looked for once the voice has stopped, in pages found for it alone,
     * so the pages kept for reading stay, to the end of the PDF if that's [MOST_PAGES_AFTER] pages
     * on at most; a PDF that goes on further is taken to have some.
     */
    suspend fun goesOnAfter(index: Int): Boolean {
        val first = index + MOST_EMPTY_PAGES + 1
        if (pdf.pageCount - first > MOST_PAGES_AFTER) return true
        // A page's sentences are needed once, but its lines are kept for the pages after it,
        // which are found with them, so each page is read about once.
        val pages = SpokenPages(pdf, kept = 1, compute)
        return (first until pdf.pageCount).any { pages.on(it).sentences.isNotEmpty() }
    }

    /**
     * Why reading can't start at page [index], where [startAt] finds no sentence: there's no text
     * from there to the PDF's end, or on the pages it looks through.
     */
    fun nothingFrom(index: Int): ReadAloudTrouble {
        val last = index + MOST_EMPTY_PAGES - 1
        return if (last >= pdf.pageCount - 1) ReadAloudTrouble.NothingToRead
        else ReadAloudTrouble.NoTextOn(index..last)
    }

    /**
     * Reading stopped: every page is empty, so a speech reader still starting gives up at once, and
     * nothing read before is found.
     */
    fun stopReading() {
        stopped = true
        newTurn()
    }

    /**
     * Where [sentence], the one Readium's speech reader is reading, is in the PDF: its page, and
     * where it's drawn there. Null if it's not one of the PDF's sentences, or it's from an earlier
     * turn than the one reading is in once it's found.
     */
    override suspend fun sentenceOn(sentence: Locator): PdfSentence? {
        val id = SentenceId.of(sentence) ?: return null
        if (id.page !in 0 until pdf.pageCount) return null
        if (parts[partOf(id.page)] != sentence.href.removeFragment()) return null
        val spoken = spokenPages.on(id.page)
        val said =
            sentence.text.highlight?.let { highlight ->
                spoken.rangeOf(id.index, sentence.text.before.orEmpty(), highlight)
            }
        val found =
            PdfSentence(
                page = id.page,
                index = said?.let { spoken.sentenceAt(it.first) } ?: id.index,
                boxes = said?.let { boxesOf(id.page, it) }.orEmpty(),
            )
        // Looked at last, as reading can start again or jump while the page is read.
        return found.takeIf { id.turn == turn }
    }

    /**
     * Where [said], a range of page [index]'s text read aloud, is drawn on the page: found in the
     * page's text before the page is opened in PDFium, so only finding the boxes keeps it waiting.
     */
    private suspend fun boxesOf(index: Int, said: IntRange): List<PageBox> {
        val letters = spokenPages.lettersOn(index) ?: return emptyList()
        val drawn =
            withContext(compute) { drawnRange(letters.said, said, letters.drawn) }
                ?: return emptyList()
        return readPage(pdf, index) { it.boxesOf(listOf(drawn)).single() }.orEmpty()
    }

    /** The part page [index] is in, counting from 0. */
    private fun partOf(index: Int): Int = index / partSize

    /** The pages of [part], counting from 0. */
    private fun pagesOf(part: Int): IntRange =
        part * partSize until minOf(pdf.pageCount, (part + 1) * partSize)

    /**
     * Readium's content of the publication from where the speech reader starts, or is sent: the
     * pages read for it afresh ([Parts]), in the turn it started in.
     */
    private inner class Starts(private val context: Publication.Service.Context) : ContentService {
        override fun content(start: Locator?): Content =
            DefaultContentService(
                    manifest = context.manifest,
                    container = Parts(start?.let(SentenceId::of)),
                    services = context.services,
                    resourceContentIteratorFactories =
                        listOf(HtmlResourceContentIterator.Factory()),
                )
                .content(start)
    }

    /**
     * The PDF's parts as Readium's speech reader reads them [from] the sentence it starts at, each
     * made as it's read, its sentences saying the turn that start was made in, whenever they're
     * read. Pages more than [MOST_EMPTY_PAGES] before the start are empty, and so are those after
     * as many in a row without text: the speech reader gives up there, as it does at the end.
     */
    private inner class Parts(from: SentenceId?) : Container<Resource> {
        private val readIn = from?.turn ?: NO_TURN
        private val firstRead = (from?.page ?: 0) - MOST_EMPTY_PAGES

        /** The last page read that has text, which reading goes on from. */
        @Volatile private var lastText = from?.page ?: 0

        /** The last part whose pages were read ahead ([readAhead]). */
        @Volatile private var readAheadTo = -1

        /**
         * Whether reading pages ahead failed, which this start then leaves to the speech reader.
         */
        @Volatile private var readingAheadFailed = false

        /**
         * A page that can't be read ahead, as one PDFium can't make sense of, is left to the speech
         * reader, which says reading failed as it reads the page itself.
         */
        private val failedReadingAhead = CoroutineExceptionHandler { _, e ->
            readingAheadFailed = true
            // Only what went wrong: what it says can hold the page's text.
            Log.w(TAG, "Reading pages ahead stopped: ${e.javaClass.name}")
        }

        override val entries: Set<Url> = parts.toSet()

        override fun get(url: Url): Resource? {
            val part = parts.indexOf(url).takeIf { it >= 0 } ?: return null
            return StringResource {
                val sentences = sentencesOf(part)
                readAhead(part + 1)
                Try.success(partXhtml(sentences, readIn))
            }
        }

        /**
         * Reads the pages from [part] on in the background, so the speech reader finds them read as
         * it comes to them rather than keeping the voice waiting while they're read: those of parts
         * without text, which it goes through before it says the sentence before them, and of the
         * next part with text, as far as reading looks for text. Once for each part, while this
         * start is the turn reading is in.
         */
        private fun readAhead(part: Int) {
            val unread = part in readAheadTo + 1 until parts.size
            if (!unread || readIn != turn || readingAheadFailed) return
            readAheadTo = part
            readingAhead?.cancel()
            readingAhead = background.launch(failedReadingAhead) { readPagesFrom(part) }
        }

        /** Reads the pages ahead from [part]'s first ([readAhead]). */
        private suspend fun readPagesFrom(part: Int) {
            val first = pagesOf(part).first
            var text = lastText
            for (page in first until pdf.pageCount) {
                val readAPartWithText =
                    page > first && page % partSize == 0 && text >= page - partSize
                // Looked at before each page, as one being read as reading stops or jumps is read
                // to its end.
                if (!goesOn() || page > text + MOST_EMPTY_PAGES || readAPartWithText) break
                readAheadTo = partOf(page)
                if (spokenPages.on(page).sentences.isNotEmpty()) text = page
            }
        }

        /** Whether reading goes on from this start: it hasn't stopped, nor started elsewhere. */
        private fun goesOn(): Boolean = !stopped && readIn == turn

        /** The sentences of [part]'s pages, of each page read that has any. */
        private suspend fun sentencesOf(part: Int): Map<Int, List<String>> = buildMap {
            val pages = pagesOf(part).let { maxOf(it.first, firstRead)..it.last }
            for (page in pages) {
                if (stopped || givesUpAt(page)) break
                val sentences = spokenPages.on(page).sentences
                if (sentences.isNotEmpty()) {
                    put(page, sentences)
                    lastText = maxOf(lastText, page)
                }
            }
        }

        /**
         * Whether reading gives up at [page], as many pages on from the last with text as it looks
         * through, which it says if it's still the turn this start was made in.
         */
        private fun givesUpAt(page: Int): Boolean {
            val givesUp = page > lastText + MOST_EMPTY_PAGES
            // A speech reader sent elsewhere since, or the publication's own pages, can't say
            // reading gave up.
            if (givesUp && readIn == turn) gaveUp = GaveUp(readIn, lastText)
            return givesUp
        }

        // The PDF is the reader's to close.
        override fun close() = Unit
    }

    companion object {
        /**
         * The most pages read-aloud looks through for text, from where it starts, or from the last
         * page with text as it reads on: a book's photographs take 8 or 16 pages, with a blank page
         * or two around them, and a scanned PDF has none in any of them.
         */
        const val MOST_EMPTY_PAGES = 20

        /**
         * How many parts a PDF is read in, unless they'd be longer than [MOST_PART_PAGES]: a longer
         * PDF is read in more parts, of that many pages.
         */
        const val PARTS = 100

        /**
         * The most pages a part holds, as the speech reader reads a part whole before it's read.
         */
        const val MOST_PART_PAGES = 10

        /**
         * The most pages looked through for text after those reading gave up in ([goesOnAfter]):
         * PDFium opens each, keeping the pages and search waiting meanwhile, and a scan's thousands
         * would take minutes.
         */
        private const val MOST_PAGES_AFTER = 200

        /** The turn of a sentence read from where reading didn't start, which is never found. */
        private const val NO_TURN = -1
    }
}

/** Reading gave up looking for text in [turn], after page [after], counting from 0. */
private data class GaveUp(val turn: Int, val after: Int)

/**
 * The XHTML Readium's speech reader reads for a part of a PDF read in [turn]: the sentences of each
 * of its [pages], by page, each a paragraph whose id says the turn, the page and its place there
 * ([SentenceId]), so a sentence's locator says which one it is. Readium unescapes the text it reads
 * once more than an XML parser does, so ampersands are escaped twice, and it reads the text as it
 * is.
 */
internal fun partXhtml(pages: Map<Int, List<String>>, turn: Int): String = buildString {
    append("""<?xml version="1.0" encoding="utf-8"?>""")
    append("""<html xmlns="http://www.w3.org/1999/xhtml"><head><title></title></head><body>""")
    for ((page, sentences) in pages) {
        sentences.forEachIndexed { index, text ->
            append("""<p id="${SentenceId(turn, page, index).id}">""")
            append(escape(text).replace("&", "&amp;")).append("</p>")
        }
    }
    append("</body></html>")
}

/**
 * A sentence as its paragraph's id names it: the [turn] its page was read in, the [page] and its
 * [index] there, counting from 0.
 */
private data class SentenceId(val turn: Int, val page: Int, val index: Int) {
    /** "t2p14s0", for the first sentence of the 15th page, read in the second turn. */
    val id: String
        get() = "t${turn}p${page}s$index"

    companion object {
        private val ID = Regex("""#t(\d+)p(\d+)s(\d+)""")

        /** The sentence [locator]'s CSS selector names, if it names one of a PDF's. */
        fun of(locator: Locator): SentenceId? {
            val found = locator.locations.cssSelector?.let(ID::matchEntire) ?: return null
            val (turn, page, index) = found.destructured
            return SentenceId(turn.toInt(), page.toInt(), index.toInt())
        }
    }
}

/**
 * A PDF's pages as read-aloud reads them ([SpokenPage]): their paragraphs and headings as the PDF
 * converter finds them ([PdfParagraphs]), but one that carries on over a page split where the page
 * ends, so each sentence read is on one page, and each split into sentences as Readium's speech
 * reader splits them. A page's are found with the pages around it, as a running head or foot is
 * told by coming back page after page, and the text's size and spacing by most of its lines. A page
 * without text, as a scan, a picture or a blank page is, has none. They're kept for the [kept]
 * pages read lately, as a page is read again to start reading at it, and to find each sentence on
 * it, and a page's letters ([lettersOn]) for the few marked lately.
 */
internal class SpokenPages(
    private val pdf: PdfText,
    kept: Int,
    private val compute: CoroutineDispatcher = Dispatchers.Default,
) {
    private val turns = Mutex()
    private val lines = LruCache<Int, List<PdfLine>>(KEPT_LINES)
    private val pages = LruCache<Int, SpokenPage>(kept)
    private val letters = LruCache<Int, PageLetters>(KEPT_LETTERS)

    /**
     * Page [index]'s sentences, in reading order: at once if they were found lately, rather than
     * after the page being found, as one read ahead.
     */
    suspend fun on(index: Int): SpokenPage =
        pages[index] ?: turns.withLock { pages[index] ?: find(index).also { pages.put(index, it) } }

    /**
     * Page [index]'s text, as it's read aloud and as PDFium reads it, in letters, to find where a
     * sentence read aloud is drawn on it; null once the PDF is closed, or if PDFium can't open the
     * page.
     */
    suspend fun lettersOn(index: Int): PageLetters? =
        letters[index] ?: readLetters(index)?.also { letters.put(index, it) }

    /** Page [index]'s letters ([lettersOn]), read anew. */
    private suspend fun readLetters(index: Int): PageLetters? {
        val said = on(index).text
        val drawn = readPage(pdf, index) { it.text } ?: return null
        return withContext(compute) { PageLetters(Letters.of(said), Letters.of(drawn)) }
    }

    private suspend fun find(index: Int): SpokenPage {
        if (linesOf(index).isEmpty()) return SpokenPage(emptyList())
        val around = pagesAround(index, pdf.pageCount)
        val pages = around.map { linesOf(it) }
        return withContext(compute) {
            val sentences = sentencesIn(language = null)
            val paragraphs =
                PdfParagraphs(
                        pages,
                        acrossPages = false,
                        pageCount = pdf.pageCount,
                        shows = { false },
                    )
                    .parts
                    .filter { it.page == index - around.first }
                    .flatMap(::spokenOf)
                    .map { said ->
                        val text = readable(said)
                        sentences.tokenize(text).map(text::substring)
                    }
            SpokenPage(paragraphs.filter { it.isNotEmpty() })
        }
    }

    /**
     * What [part] says aloud: its text, or a table's rows, one after another; a picture, nothing.
     */
    private fun spokenOf(part: PdfPart): List<String> =
        when (part) {
            is PdfPart.Text -> listOf(part.text)
            is PdfPart.Table ->
                part.rows.map { row -> row.filter { it.isNotEmpty() }.joinToString(", ") }
            is PdfPart.Figure -> listOf(part.said).filter { it.isNotEmpty() }
            is PdfPart.Picture -> emptyList()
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
        const val KEPT_LETTERS = 4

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

/** A PDF page's text in letters ([Letters]): as it's [said] aloud, and as PDFium has it [drawn]. */
internal class PageLetters(val said: Letters, val drawn: Letters)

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
