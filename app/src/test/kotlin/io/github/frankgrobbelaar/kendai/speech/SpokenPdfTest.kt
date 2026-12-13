@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.speech

import io.github.frankgrobbelaar.kendai.books.FakePdf
import io.github.frankgrobbelaar.kendai.books.FakePdf.Companion.SHORT
import io.github.frankgrobbelaar.kendai.books.FakePdf.Companion.line
import io.github.frankgrobbelaar.kendai.books.PdfSearch
import io.github.frankgrobbelaar.kendai.convert.PdfLine
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.html.cssSelector
import org.readium.r2.shared.publication.services.content.Content
import org.readium.r2.shared.publication.services.content.TextContentTokenizer
import org.readium.r2.shared.publication.services.content.content
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.readium.r2.shared.util.tokenizer.TextUnit
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog

// Readium's URLs are Android's.
@RunWith(RobolectricTestRunner::class)
class SpokenPdfTest {
    private fun pdfOf(vararg pages: List<PdfLine>) = FakePdf(pages.toList())

    /** A page of one short paragraph. */
    private val text = listOf(line("Some text.", 0, right = SHORT))

    /**
     * The sentences Readium's speech reader reads in [spoken], from [start], or the PDF's start for
     * null, as it reads them: the content of the PDF's publication, split into sentences.
     */
    private suspend fun sentencesFrom(spoken: SpokenPdf, start: Locator?): List<Locator> {
        val content = checkNotNull(spoken.publication.content(start)).iterator()
        val sentences = TextContentTokenizer(language = null, unit = TextUnit.Sentence)
        return buildList {
            while (content.hasNext()) {
                for (element in sentences.tokenize(content.next())) {
                    (element as? Content.TextElement)?.segments?.forEach { add(it.locator) }
                }
            }
        }
    }

    /** The sentences read in [spoken] from the top of page [from], if there's any to read. */
    private suspend fun sentencesOf(spoken: SpokenPdf, from: Int = 0): List<Locator> =
        spoken.startAt(from)?.let { sentencesFrom(spoken, spoken.readFrom(it)) }.orEmpty()

    /** What's read aloud of [spoken], from the top of page [from]. */
    private suspend fun said(spoken: SpokenPdf, from: Int = 0): List<String?> =
        sentencesOf(spoken, from).map { it.text.highlight }

    /** What's read aloud of [spoken] from [start], or the PDF's start for null. */
    private suspend fun saidFrom(spoken: SpokenPdf, start: Locator?): List<String?> =
        sentencesFrom(spoken, start).map { it.text.highlight }

    /**
     * The page of [pdf] that [sentence] is on, and the text of it that's marked, which the fake PDF
     * says by where it's drawn.
     */
    private suspend fun SpokenPdf.marked(pdf: FakePdf, sentence: Locator): Pair<Int, String?> =
        pdf.marked(checkNotNull(sentenceOn(sentence)))

    /** A PDF of [count] pages, each a sentence of its own, a line further down than the last's. */
    private fun numbered(count: Int) = pdfOf(*Array(count) { numberedPage(it) })

    /** Page [index] of a [numbered] PDF. */
    private fun numberedPage(index: Int) =
        listOf(line(sentenceOf(index), 10 + index % 50, right = SHORT))

    /** The sentence of page [index] of a [numbered] PDF: letters, as a page's number isn't read. */
    private fun sentenceOf(index: Int) = "Its words are ${'a' + index / 26}${'a' + index % 26}."

    /** Waits for [done], which work in the background makes true. */
    private fun soon(done: () -> Boolean) {
        repeat(SOON_TRIES) {
            if (done()) return
            Thread.sleep(SOON_PAUSE_MILLIS)
        }
        throw AssertionError("It never happened")
    }

    private fun FakePdf.marked(sentence: PdfSentence): Pair<Int, String?> {
        val text = textOf(sentence.page)
        return sentence.page to
            sentence.boxes.singleOrNull()?.let { text.substring(it.left.toInt()..it.right.toInt()) }
    }

    @Test
    fun `the PDF's pages are read in order, in parts of XHTML`() {
        val spoken = SpokenPdf(pdfOf(emptyList(), emptyList()), "A PDF")

        val parts = spoken.publication.readingOrder

        assertEquals(listOf("part-1.xhtml", "part-2.xhtml"), parts.map { it.url().toString() })
        assertEquals(MediaType.XHTML, parts.first().mediaType)
        assertEquals("A PDF", spoken.publication.metadata.title)
    }

    @Test
    fun `a part is XHTML with a paragraph for each sentence of its pages, escaped twice`() {
        assertEquals(
            """<?xml version="1.0" encoding="utf-8"?>""" +
                """<html xmlns="http://www.w3.org/1999/xhtml"><head><title></title></head><body>""" +
                """<p id="t2p4s0">Fish &amp;amp; chips</p>""" +
                """<p id="t2p4s1">&amp;lt;for &amp;quot;two&amp;quot;&amp;gt;</p>""" +
                """<p id="t2p6s0">Peas</p>""" +
                "</body></html>",
            partXhtml(mapOf(4 to listOf("Fish & chips", "<for \"two\">"), 6 to listOf("Peas")), 2),
        )
    }

    @Test
    fun `a long PDF is read in parts of 10 pages at most, so the voice never waits long for one`() {
        // Readium's speech reader reads a part whole before it goes on into it.
        val spoken = SpokenPdf(pdfOf(*Array(5_000) { emptyList() }), "A PDF")
        val parts = spoken.publication.readingOrder

        val last = spoken.readFrom(PdfSentence(page = 4_999, index = 0, boxes = emptyList()))

        assertEquals(500, parts.size)
        assertEquals(parts.last().url(), last.href)
        assertEquals("#t0p4999s0", last.locations.cssSelector)
    }

    @Test
    fun `the pages of a part are read in order, each sentence found on its own page`() = runTest {
        // 250 pages, so three to a part: the first six have text, each a line further down than
        // the last, so none is taken for a running head.
        val words =
            listOf(
                "The garden was quiet.",
                "The gate was shut.",
                "The path was long.",
                "The house was dark.",
                "The painter came at noon.",
                "He set up his easel.",
            )
        val pdf =
            pdfOf(
                *Array(250) { page ->
                    words
                        .getOrNull(page)
                        ?.let { listOf(line(it, row = 10 + page, right = SHORT)) }
                        .orEmpty()
                }
            )
        val spoken = SpokenPdf(pdf, "A PDF")

        val sentences = sentencesOf(spoken)
        val fromTheFifth = sentencesOf(spoken, from = 4)

        assertEquals(84, spoken.publication.readingOrder.size)
        assertEquals(
            words.mapIndexed { page, text -> page to text },
            sentences.map { spoken.marked(pdf, it) },
        )
        assertEquals(words.drop(4), fromTheFifth.map { it.text.highlight })
        assertEquals(listOf(4, 5), fromTheFifth.map { spoken.sentenceOn(it)?.page })
    }

    @Test
    fun `as a part is read, the pages after it are read ahead, in the background`() = runTest {
        // A thousand pages, ten to a part, the first with text.
        val pdf = pdfOf(text, *Array(999) { emptyList() })
        val spoken = SpokenPdf(pdf, "A PDF")
        val start = spoken.readFrom(checkNotNull(spoken.startAt(0)))

        // The speech reader reads the first part, its pages found to the 10th.
        assertTrue(checkNotNull(spoken.publication.content(start)).iterator().hasNext())

        // The pages after it are found too: the second part's, without text, and on into the
        // third, as far as reading looks for text, to the 21st page, and no further.
        soon { 20 in pdf.reads }
        Thread.sleep(SETTLE_MILLIS)
        assertEquals(20, pdf.reads.max())
    }

    // The test scheduler's advanceUntilIdle, to let the pages read ahead on the test's thread.
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `reading ahead goes on through a part without text to the next part with text`() = runTest {
        // Ten pages to a part: the second part's have no text, as a book's photographs don't.
        val pdf =
            pdfOf(*Array(1000) { if (it < 10 || it in 20..29) numberedPage(it) else emptyList() })
        // Its pages are read on the test's thread, so they've all been read once it's idle.
        val spoken = SpokenPdf(pdf, "A PDF", StandardTestDispatcher(testScheduler))
        val start = spoken.readFrom(checkNotNull(spoken.startAt(0)))

        assertTrue(checkNotNull(spoken.publication.content(start)).iterator().hasNext())
        advanceUntilIdle()

        // The speech reader reads the third part before the first part's last sentence is said,
        // and the pages its last page's paragraphs are found with, three after it; and no further.
        assertEquals(32, pdf.reads.max())
    }

    @Test
    fun `a page that can't be read stops reading ahead, saying only how`() = runTest {
        // Text on the first page and the 20th, ten pages to a part; the 16th can't be read once.
        val pdf = pdfOf(text, *Array(999) { if (it == 18) text else emptyList() })
        val failing = AtomicBoolean(true)
        pdf.beforeRead = {
            if (it == 15 && failing.getAndSet(false)) throw IllegalStateException("Some text.")
        }
        val spoken = SpokenPdf(pdf, "A PDF")
        val start = spoken.readFrom(checkNotNull(spoken.startAt(0)))
        val content = checkNotNull(spoken.publication.content(start)).iterator()
        assertTrue(content.hasNext())
        soon { ShadowLog.getLogsForTag("SpokenPdf").isNotEmpty() }

        // The speech reader reads the second part itself, as it would say reading failed if the
        // page couldn't be read then either; and the part after it isn't read ahead.
        content.next()
        assertTrue(content.hasNext())
        Thread.sleep(SETTLE_MILLIS)

        // The 20th page's paragraphs are found with the three pages after it, and that's all.
        assertEquals(22, pdf.reads.max())
        val warning = ShadowLog.getLogsForTag("SpokenPdf").single()
        assertTrue(IllegalStateException::class.java.name in warning.msg)
        assertFalse("Some text." in warning.msg)
        assertNull(warning.throwable)
    }

    @Test
    fun `a sentence on a page found lately is found at once, while pages are read ahead`() =
        runTest {
            val pdf = pdfOf(text, *Array(999) { emptyList() })
            val spoken = SpokenPdf(pdf, "A PDF")
            // Reading the second part ahead waits at its 16th page.
            val held = CompletableDeferred<Unit>()
            pdf.beforeRead = { if (it == 15) held.await() }
            val start = spoken.readFrom(checkNotNull(spoken.startAt(0)))
            val content = checkNotNull(spoken.publication.content(start)).iterator()
            assertTrue(content.hasNext())
            val first = content.next().locator
            soon { 15 in pdf.reads }

            // Waited for in real time, as finding it reads the page on other threads.
            val found =
                withContext(Dispatchers.Default) {
                    withTimeoutOrNull(WAIT_MILLIS) { spoken.sentenceOn(first) }
                }
            held.complete(Unit)

            assertEquals(0, found?.page)
        }

    @Test
    fun `reading ahead stops at the next page as reading stops or jumps`() = runTest {
        readingAheadStops { it.stopReading() }
        readingAheadStops { it.newTurn() }
    }

    /** Checks that reading pages ahead stops at the next page once [stop] is done to the PDF. */
    private suspend fun readingAheadStops(stop: (SpokenPdf) -> Unit) {
        val pdf = pdfOf(text, *Array(999) { emptyList() })
        val spoken = SpokenPdf(pdf, "A PDF")
        // Reading the second part ahead waits at its 16th page, where stopping can't cut it short.
        val held = CompletableDeferred<Unit>()
        pdf.beforeRead = { if (it == 15) withContext(NonCancellable) { held.await() } }
        val start = spoken.readFrom(checkNotNull(spoken.startAt(0)))
        checkNotNull(spoken.publication.content(start)).iterator().hasNext()
        soon { 15 in pdf.reads }

        stop(spoken)
        held.complete(Unit)

        Thread.sleep(SETTLE_MILLIS)
        assertEquals(15, pdf.reads.max())
    }

    @Test
    fun `a PDF is read across the edges of its parts, whatever their size`() = runTest {
        // Two pages to a part, the last of one; then three to a part, the last of one.
        val pages101 = SpokenPdf(numbered(101), "A PDF")
        val pages250 = SpokenPdf(numbered(250), "A PDF")

        assertEquals(listOf("Some text."), said(SpokenPdf(pdfOf(text), "A PDF")))
        assertEquals(51, pages101.publication.readingOrder.size)
        assertEquals((98..100).map(::sentenceOf), said(pages101, from = 98))
        assertEquals(listOf(sentenceOf(100)), said(pages101, from = 100))
        assertEquals(84, pages250.publication.readingOrder.size)
        assertEquals((248..249).map(::sentenceOf), said(pages250, from = 248))
    }

    @Test
    fun `reading on gives up at the 20th page without text in a row, across parts`() = runTest {
        val none = emptyList<PdfLine>()
        // 150 pages, two to a part: 20 without text after the first, the next with text the
        // second of its part, or the first; and 19 without.
        val gap = SpokenPdf(pdfOf(text, *Array(20) { none }, text, *Array(128) { none }), "A PDF")
        val gapToAPart =
            SpokenPdf(pdfOf(none, text, *Array(20) { none }, text, *Array(127) { none }), "A PDF")
        val shorter =
            SpokenPdf(pdfOf(text, *Array(19) { none }, text, *Array(129) { none }), "A PDF")

        assertEquals(listOf("Some text."), said(gap))
        assertEquals(0, gap.gaveUpAfter())
        assertEquals(listOf("Some text."), said(gapToAPart, from = 1))
        assertEquals(1, gapToAPart.gaveUpAfter())
        assertEquals(listOf("Some text.", "Some text."), said(shorter))
        assertEquals(20, shorter.gaveUpAfter())
    }

    @Test
    fun `a page's text is read as it's written, whatever its letters`() = runTest {
        val spoken =
            SpokenPdf(
                pdfOf(
                    listOf(
                        line("Fish & chips <for two>, said \"Tom\".", 0, right = SHORT),
                        line("In HTML, & is &amp; and < is &lt;.", 1, right = SHORT),
                    )
                ),
                "A PDF",
            )

        assertEquals(
            listOf("Fish & chips <for two>, said \"Tom\".", "In HTML, & is &amp; and < is &lt;."),
            said(spoken),
        )
    }

    @Test
    fun `a broken letter is left out of what's read, and a whole one kept`() = runTest {
        // Half of a letter outside Unicode's first plane, without its other half, then a whole
        // one, mathematical bold A.
        val spoken =
            SpokenPdf(
                pdfOf(listOf(line("A broken \uD835 letter, and a whole 𝐀 one.", 0))),
                "A PDF",
            )

        assertEquals(listOf("A broken letter, and a whole 𝐀 one."), said(spoken))
    }

    @Test
    fun `a page without text, a picture's or a blank one, is passed over`() = runTest {
        val spoken =
            SpokenPdf(
                pdfOf(
                    listOf(line("The first page.", 0, right = SHORT)),
                    emptyList(),
                    listOf(line("The third page.", 0, right = SHORT)),
                ),
                "A PDF",
            )

        assertEquals(listOf("The first page.", "The third page."), said(spoken))
        val fromTheSecond = sentencesOf(spoken, from = 1)
        assertEquals(listOf("The third page."), fromTheSecond.map { it.text.highlight })
        assertEquals(2, spoken.sentenceOn(fromTheSecond.single())?.page)
        assertEquals(2, spoken.startAt(1)?.page)
    }

    @Test
    fun `a PDF without text has nothing to read`() = runTest {
        val spoken = SpokenPdf(pdfOf(emptyList(), emptyList()), "A PDF")

        assertNull(spoken.startAt(0))
        assertEquals(ReadAloudTrouble.NothingToRead, spoken.nothingFrom(0))
        assertEquals(emptyList<String>(), saidFrom(spoken, null))
    }

    @Test
    fun `reading starts at the first of the next 20 pages with text, or not at all`() = runTest {
        val none = emptyList<PdfLine>()
        // A page of text, then 19 pages without, then text again: the 20th page from the second.
        val spoken = SpokenPdf(pdfOf(text, *Array(19) { none }, text), "A PDF")
        // A page of text, then 20 pages without, then text again: the 21st.
        val gap = SpokenPdf(pdfOf(text, *Array(20) { none }, text), "A PDF")

        assertEquals(20, spoken.startAt(1)?.page)
        assertNull(gap.startAt(1))
        assertEquals(ReadAloudTrouble.NoTextOn(1..20), gap.nothingFrom(1))
    }

    @Test
    fun `reading starts at the top of the page, and says the sentence it reads first`() = runTest {
        val pdf =
            pdfOf(
                listOf(line("The first page.", 0, right = SHORT)),
                listOf(
                    line("The second page.", 0, right = SHORT),
                    line("Its end.", 1, right = SHORT),
                ),
            )
        val spoken = SpokenPdf(pdf, "A PDF")

        val start = checkNotNull(spoken.startAt(1))
        val locator = spoken.readFrom(start)

        assertEquals("part-2.xhtml", locator.href.toString())
        assertEquals("#t0p1s0", locator.locations.cssSelector)
        assertEquals(0, start.index)
        assertEquals(1 to "The second page.", pdf.marked(start))
        assertEquals(listOf("The second page.", "Its end."), said(spoken, from = 1))
    }

    @Test
    fun `reading can start at any of a page's sentences, as Back does`() = runTest {
        val pdf = pdfOf(listOf(line("It was the best of times. It was the worst of times.", 0)))
        val spoken = SpokenPdf(pdf, "A PDF")

        val start = checkNotNull(spoken.startAt(0, sentence = 1))
        val locator = spoken.readFrom(start)
        val sentences = sentencesFrom(spoken, locator)

        assertEquals("#t0p0s1", locator.locations.cssSelector)
        assertEquals(0 to "It was the worst of times.", pdf.marked(start))
        assertEquals(listOf("It was the worst of times."), sentences.map { it.text.highlight })
        assertEquals(1, spoken.sentenceOn(sentences.single())?.index)
    }

    @Test
    fun `a search's find is read from the start of the paragraph that holds it`() = runTest {
        val pdf =
            pdfOf(
                listOf(
                    line("The garden was quiet in the morning, and nobody came to the gate", 0),
                    line("all day. Nobody came.", 1, right = SHORT),
                    line("Then a painter arrived with his easel. He set it up by the", 2),
                    line("gate. He painted the lilies.", 3, right = SHORT),
                )
            )
        val spoken = SpokenPdf(pdf, "A PDF")
        val found = PdfSearch(pdf).find("lilies").toList().flatMap { it.found }.single()

        val start = checkNotNull(spoken.startAt(found))

        assertEquals(2, start.index)
        assertEquals(
            listOf(
                "Then a painter arrived with his easel.",
                "He set it up by the gate.",
                "He painted the lilies.",
            ),
            saidFrom(spoken, spoken.readFrom(start)),
        )
    }

    @Test
    fun `once reading stops, the pages read as empty at once, so starting gives up`() = runTest {
        val pdf =
            pdfOf(
                listOf(line("The first page.", 0, right = SHORT)),
                listOf(line("The second page.", 0, right = SHORT)),
            )
        val spoken = SpokenPdf(pdf, "A PDF")

        spoken.stopReading()

        assertEquals(emptyList<String>(), saidFrom(spoken, null))
        assertEquals(emptyList<Int>(), pdf.reads)
        spoken.readFrom(checkNotNull(spoken.startAt(0)))
        assertEquals(listOf("The first page.", "The second page."), saidFrom(spoken, null))
    }

    @Test
    fun `a sentence read before reading starts again or jumps isn't found`() = runTest {
        val spoken = SpokenPdf(pdfOf(text), "A PDF")
        val before = sentencesOf(spoken).single()

        spoken.newTurn()

        assertNull(spoken.sentenceOn(before))
        // What the speech reader reads from then on is.
        assertEquals(0, spoken.sentenceOn(sentencesOf(spoken).single())?.page)
    }

    @Test
    fun `a page read on to from where reading was before it jumped isn't found`() = runTest {
        val spoken = SpokenPdf(pdfOf(text, text), "A PDF")
        // The speech reader reads the first page where it started, and the second only once reading
        // has jumped elsewhere.
        val start = spoken.readFrom(checkNotNull(spoken.startAt(0)))
        val content = checkNotNull(spoken.publication.content(start)).iterator()
        assertTrue(content.hasNext())
        assertEquals(0, spoken.sentenceOn(content.next().locator)?.page)

        spoken.newTurn()

        assertTrue(content.hasNext())
        val second = content.next().locator
        assertNull(spoken.sentenceOn(second))
        assertEquals("part-2.xhtml", second.href.toString())
    }

    @Test
    fun `a sentence being found as reading jumps isn't found`() = runTest {
        val pdf = pdfOf(text)
        val spoken = SpokenPdf(pdf, "A PDF")
        val sentence = sentencesOf(spoken).single()
        // Reading jumps while the page is read to find where the sentence is drawn.
        pdf.beforeRead = { spoken.newTurn() }

        assertNull(spoken.sentenceOn(sentence))
    }

    @Test
    fun `reading on gives up after 20 pages in a row without text, as starting does`() = runTest {
        val none = emptyList<PdfLine>()
        // Text, then 20 pages without, then text again: the 21st page after it.
        val pdf = pdfOf(text, *Array(20) { none }, text, text)
        // Text, then 19 pages without, then text again: the 20th.
        val spoken = SpokenPdf(pdfOf(text, *Array(19) { none }, text), "A PDF")
        val gap = SpokenPdf(pdf, "A PDF")

        assertEquals(listOf("Some text.", "Some text."), said(spoken))
        assertNull(spoken.gaveUpAfter())
        assertEquals(listOf("Some text."), said(gap))
        assertEquals(0, gap.gaveUpAfter())
        // The pages after the 20th without text aren't read at all.
        assertEquals(20, pdf.reads.max())
        // Starting again, or jumping, starts looking anew.
        gap.newTurn()
        assertNull(gap.gaveUpAfter())
    }

    @Test
    fun `a speech reader sent elsewhere since doesn't say reading gave up`() = runTest {
        val none = emptyList<PdfLine>()
        val spoken = SpokenPdf(pdfOf(text, *Array(20) { none }, text), "A PDF")
        // The speech reader starts, and reading jumps before it reads on.
        val start = spoken.readFrom(checkNotNull(spoken.startAt(0)))
        val before = checkNotNull(spoken.publication.content(start)).iterator()
        spoken.newTurn()

        // Where reading jumped, it reads on and gives up; then the speech reader from before does.
        said(spoken)
        assertEquals(0, spoken.gaveUpAfter())
        while (before.hasNext()) before.next()

        assertEquals(0, spoken.gaveUpAfter())
    }

    @Test
    fun `looking back from where it starts, the speech reader reads 20 pages at most`() = runTest {
        val pdf = pdfOf(text, *Array(29) { emptyList<PdfLine>() }, text)
        val spoken = SpokenPdf(pdf, "A PDF")
        val start = checkNotNull(spoken.startAt(30))

        val locator = spoken.readFrom(start)
        pdf.reads.clear()
        val content = checkNotNull(spoken.publication.content(locator)).iterator()

        // The text on the first page is too far back to be found.
        assertFalse(content.hasPrevious())
        assertEquals(10, pdf.reads.min())
    }

    @Test
    fun `each sentence is marked on its page, across its lines, through its full stop`() = runTest {
        val pdf =
            pdfOf(
                listOf(
                    line("It was the best of times. It was the worst", 0),
                    line("of times. It was the age of wisdom.", 1, right = SHORT),
                ),
                listOf(
                    line("The ﬁrst ﬂoor of the gar-", 0),
                    line("den house was empty.", 1, right = SHORT),
                ),
            )
        val spoken = SpokenPdf(pdf, "A PDF")

        val marked = sentencesOf(spoken).map { spoken.marked(pdf, it) }

        assertEquals(
            listOf(
                0 to "It was the best of times.",
                0 to "It was the worst\r\nof times.",
                0 to "It was the age of wisdom.",
                1 to "The ﬁrst ﬂoor of the gar-\r\nden house was empty.",
            ),
            marked,
        )
    }

    @Test
    fun `a page's text, which marks are found in, is read once for all its sentences`() = runTest {
        val pdf =
            pdfOf(
                listOf(
                    line("It was the best of times. It was the worst of times. It was the", 0),
                    line("age of wisdom.", 1, right = SHORT),
                )
            )
        val spoken = SpokenPdf(pdf, "A PDF")

        val marked = sentencesOf(spoken).map { spoken.marked(pdf, it) }

        assertEquals(3, marked.size)
        assertEquals(listOf(0), pdf.texts)
    }

    @Test
    fun `a sentence whose words come again on its page is marked where it's read`() = runTest {
        val yes = "“Yes.”"
        val pdf =
            pdfOf(
                listOf(
                    line("She asked him if he would come with her, as the sun went down", 0),
                    line("over the hills and the light went out of the valley, and the", 1),
                    line("birds were still.", 2, right = SHORT),
                    line(yes, 3, right = SHORT),
                    line("“Now?”", 4, right = SHORT),
                    line(yes, 5, right = SHORT),
                )
            )
        val spoken = SpokenPdf(pdf, "A PDF")
        val text = pdf.textOf(0)

        val (first, second) = sentencesOf(spoken).filter { it.text.highlight == yes }

        assertEquals(0 to yes, spoken.marked(pdf, first))
        assertEquals(text.indexOf(yes), spoken.sentenceOn(first)?.boxes?.single()?.left?.toInt())
        assertEquals(
            text.lastIndexOf(yes),
            spoken.sentenceOn(second)?.boxes?.single()?.left?.toInt(),
        )
    }

    @Test
    fun `a paragraph running over a page is read in two, each part on its own page`() = runTest {
        val pdf =
            pdfOf(
                listOf(
                    line("The first page ends in the middle of a", 0),
                    line("sentence, which carries on over the", 1),
                ),
                listOf(line("page, and on to its end.", 0, right = SHORT)),
            )
        val spoken = SpokenPdf(pdf, "A PDF")

        assertEquals(
            listOf(
                0 to
                    "The first page ends in the middle of a\r\nsentence, which carries on over the",
                1 to "page, and on to its end.",
            ),
            sentencesOf(spoken).map { spoken.marked(pdf, it) },
        )
    }

    @Test
    fun `running heads and page numbers aren't read`() = runTest {
        val words =
            listOf(
                "It was the best of times, it was the worst of times.",
                "Call me Ishmael, said the man at the door of the inn.",
                "Happy families are all alike, and that is all there is.",
            )
        val pages = words.mapIndexed { i, text ->
            listOf(
                line("TWO CITIES", -3, size = 8f),
                line(text, 0, right = SHORT),
                line("${i + 1}", 50, size = 8f, right = SHORT),
            )
        }

        assertEquals(words, said(SpokenPdf(pdfOf(*pages.toTypedArray()), "A PDF")))
    }

    @Test
    fun `a page that can't be opened has nothing to read`() = runTest {
        val pdf =
            FakePdf(
                listOf(
                    listOf(line("The first page.", 0, right = SHORT)),
                    listOf(line("The broken page.", 0, right = SHORT)),
                ),
                broken = setOf(1),
            )
        val spoken = SpokenPdf(pdf, "A PDF")

        val sentences = sentencesOf(spoken)

        assertEquals(listOf("The first page."), sentences.map { it.text.highlight })
        assertEquals(0 to "The first page.", spoken.marked(pdf, sentences.single()))
    }

    @Test
    fun `a sentence that isn't on one of the PDF's pages isn't found`() = runTest {
        val spoken = SpokenPdf(pdfOf(listOf(line("The only page.", 0, right = SHORT))), "A PDF")
        val sentence = sentencesOf(spoken).single()

        assertNull(spoken.sentenceOn(sentence.copy(href = checkNotNull(Url("part-9.xhtml")))))
    }

    private companion object {
        const val SOON_TRIES = 300
        const val SOON_PAUSE_MILLIS = 10L

        /** Longer than reading on would take, had it not stopped. */
        const val SETTLE_MILLIS = 300L

        /** Longer than finding a sentence takes, but for waiting on pages read ahead. */
        const val WAIT_MILLIS = 1_000L
    }
}
