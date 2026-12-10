@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.speech

import io.github.frankgrobbelaar.kendai.books.FakePdf
import io.github.frankgrobbelaar.kendai.books.FakePdf.Companion.SHORT
import io.github.frankgrobbelaar.kendai.books.FakePdf.Companion.line
import io.github.frankgrobbelaar.kendai.books.PdfSearch
import io.github.frankgrobbelaar.kendai.convert.PdfLine
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    private fun FakePdf.marked(sentence: PdfSentence): Pair<Int, String?> {
        val text = textOf(sentence.page)
        return sentence.page to
            sentence.boxes.singleOrNull()?.let { text.substring(it.left.toInt()..it.right.toInt()) }
    }

    @Test
    fun `the PDF's pages are read in order, each a page of XHTML`() {
        val spoken = SpokenPdf(pdfOf(emptyList(), emptyList()), "A PDF")

        val pages = spoken.publication.readingOrder

        assertEquals(listOf("page-1.xhtml", "page-2.xhtml"), pages.map { it.url().toString() })
        assertEquals(MediaType.XHTML, pages.first().mediaType)
        assertEquals("A PDF", spoken.publication.metadata.title)
    }

    @Test
    fun `a page is XHTML with a paragraph for each of its sentences, escaped twice`() {
        assertEquals(
            """<?xml version="1.0" encoding="utf-8"?>""" +
                """<html xmlns="http://www.w3.org/1999/xhtml"><head><title></title></head><body>""" +
                """<p id="t2s0">Fish &amp;amp; chips</p>""" +
                """<p id="t2s1">&amp;lt;for &amp;quot;two&amp;quot;&amp;gt;</p>""" +
                "</body></html>",
            pageXhtml(listOf("Fish & chips", "<for \"two\">"), turn = 2),
        )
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

        assertEquals("page-2.xhtml", locator.href.toString())
        assertEquals("#t0s0", locator.locations.cssSelector)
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

        assertEquals("#t0s1", locator.locations.cssSelector)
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
    fun `a sentence being found as reading jumps isn't found`() = runTest {
        val pdf = pdfOf(text)
        val spoken = SpokenPdf(pdf, "A PDF")
        val sentence = sentencesOf(spoken).single()
        // Reading jumps while the page is read to find where the sentence is drawn.
        pdf.beforeRead = { spoken.newTurn() }

        assertNull(spoken.sentenceOn(sentence))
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

        assertNull(spoken.sentenceOn(sentence.copy(href = checkNotNull(Url("page-9.xhtml")))))
    }
}
