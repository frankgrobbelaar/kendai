package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.MAX_ENTRY_BYTES
import io.github.frankgrobbelaar.kendai.library.Samples
import io.github.frankgrobbelaar.kendai.within
import java.io.File
import java.lang.management.ManagementFactory
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * However a document is written, it converts in time and memory a phone has, says how far it's got
 * as it goes, so Cancel stops it soon, and keeps to what a book can hold.
 */
@RunWith(RobolectricTestRunner::class)
class DocumentLimitsTest {
    @get:Rule val folder = TemporaryFolder()

    private fun html(text: String): File = Samples.text(File(folder.root, "Page.html"), text)

    /** The book [markdown] in a folder with the drawing [svg], as map.svg, makes. */
    private fun withDrawing(svg: String, markdown: String = "![Map](map.svg)"): WebBook {
        val guide = folder.newFolder()
        File(guide, "map.svg").writeText(svg)
        return DocumentConverter.readMarkdown(Samples.text(File(guide, "Guide.md"), markdown))
    }

    @Test
    fun `a drawing's paint that points at its own parts again and again converts at once`() {
        val paint = "url(#".repeat(20_000)
        val page =
            """<html><body><p id="x">a</p><svg viewBox="0 0 1 1"><g id="x"></g>""" +
                """<rect width="1" height="1" fill="$paint"/></svg></body></html>"""

        val web = within(seconds = 5) { DocumentConverter.readHtml(html(page)) }

        assertTrue(web.chapters.single().body.contains("""<g id="x-1"></g>"""))
    }

    @Test
    fun `thousands of elements with the same id convert at once, each with an id of its own`() {
        val page = "<html><body>" + "<b id=n>x</b>".repeat(30_000) + "</body></html>"

        val web = within(seconds = 5) { DocumentConverter.readHtml(html(page)) }

        val body = web.chapters.single().body
        assertTrue(body.startsWith("""<b id="n">x</b><b id="n-1">x</b><b id="n-2">x</b>"""))
        assertTrue(body.endsWith("""<b id="n-29999">x</b>"""))
    }

    @Test
    fun `a big page says how far it's got every thousand elements of each step, so Cancel holds`() {
        val page = "<html><body>" + "<p id=n>x</p>".repeat(20_000) + "</body></html>"
        val told = mutableListOf<Float>()

        DocumentConverter.readHtml(html(page)) { told += it }

        // Twenty reports each as the page is parsed, as its body is copied and as its ids are made.
        assertTrue(told.size.toString(), told.size >= 60)
        assertEquals(told.sorted(), told)
    }

    @Test
    fun `a page's direction and language are kept only as words a browser reads as them`() {
        val long = "x".repeat(100_000)
        val odd =
            DocumentConverter.readHtml(
                html(
                    """<html lang="$long" dir="up"><body lang="$long" dir="sideways">""" +
                        """<p dir="down" lang="en_GB">x</p></body></html>"""
                )
            )
        val good =
            DocumentConverter.readHtml(
                html(
                    """<html lang="zh-Hant-TW" dir="RTL"><body lang="en-GB">""" +
                        """<p dir="LTR" lang="de-CH-1996">x</p></body></html>"""
                )
            )

        assertEquals("und", odd.details.language)
        assertEquals("", odd.chapters.single().bodyAttributes)
        // As Java writes a language, with an underscore, which a browser reads as a hyphen.
        assertEquals("""<p lang="en-GB">x</p>""", odd.chapters.single().body)
        val java = DocumentConverter.readHtml(html("""<html lang="en_US"><body>x</body></html>"""))
        assertEquals("en-US", java.details.language)
        assertEquals("zh-Hant-TW", good.details.language)
        assertEquals("""dir="rtl" lang="en-GB"""", good.chapters.single().bodyAttributes)
        assertEquals("""<p dir="ltr" lang="de-CH-1996">x</p>""", good.chapters.single().body)
    }

    @Test
    fun `wrappers stop being copied into chapters past a budget, and each keeps its words`() {
        val sections = (1..500).joinToString("") { "<h1>$it</h1><p>Words $it.</p>" }
        val page =
            """<html><body dir="rtl" lang="he"><div class="${"c".repeat(100_000)}">""" +
                "$sections</div></body></html>"

        val web = DocumentConverter.readHtml(html(page))

        assertEquals(500, web.chapters.size)
        assertTrue(web.chapters.sumOf { it.body.length } < 2_000_000)
        for ((i, chapter) in web.chapters.withIndex()) {
            assertTrue(chapter.body, chapter.body.contains("<p>Words ${i + 1}.</p>"))
            assertEquals("""dir="rtl" lang="he"""", chapter.bodyAttributes)
        }
    }

    @Test
    fun `a big drawing and a big style sheet say how far they've got often, so Cancel holds`() {
        val guide = folder.newFolder()
        File(guide, "map.svg").writeText(bigDrawing())
        val documents =
            listOf(Samples.text(File(guide, "Guide.md"), "![Map](map.svg)"), html(bigSheetPage()))
        for (document in documents) {
            val gap = longestGapIn(document)

            assertTrue("${document.name}: $gap ms", gap < MOST_MILLIS_BETWEEN_REPORTS)
        }
    }

    @Test
    fun `long pages say how far they've got often, so Cancel holds`() {
        val paragraph = "word ".repeat(PARAGRAPH_WORDS).trim()
        val documents =
            listOf(
                Samples.text(File(folder.root, "Long.md"), "$paragraph\n\n".repeat(12_000)),
                Samples.text(
                    File(folder.root, "Links.html"),
                    """<p id="top">Top</p>""" + """<a href="#top">Up</a> """.repeat(110_000),
                ),
                Samples.text(File(folder.root, "Sections.html"), sections(5_000)),
                Samples.text(File(folder.root, "More sections.html"), sections(25_000)),
            )
        for (document in documents) {
            val gap = longestGapIn(document)

            assertTrue("${document.name}: $gap ms", gap < MOST_MILLIS_BETWEEN_REPORTS)
        }
    }

    /** A page of [count] sections, each a heading and a link to a place the page doesn't have. */
    private fun sections(count: Int): String =
        (1..count).joinToString("") { """<h2>Part $it</h2><p><a href="#gone$it">Gone</a></p>""" }

    /**
     * The most work, in milliseconds of its thread's own time ([workTime]), that converting
     * [document] does between two reports of how far it's got.
     */
    private fun longestGapIn(document: File): Long {
        val told = mutableListOf<Long>()
        runBlocking {
            BookConverter().convert(document, BookFormat.Epub, File(folder.root, "Out.epub")) {
                told += workTime()
            }
        }
        return told.zipWithNext { before, after -> (after - before) / NANOS_PER_MILLI }.max()
    }

    @Test
    fun `Cancel stops a big drawing's conversion soon, as it's read and as it's packed`() {
        val guide = folder.newFolder()
        File(guide, "map.svg").writeText(bigDrawing())
        val document = Samples.text(File(guide, "Guide.md"), "![Map](map.svg)")
        // Once the page is parsed, its drawing is read as it's copied; and then it's packed.
        for (stopAt in listOf(PARSED, PACKING)) {
            val to = File(folder.root, "Guide.epub")

            val work = workAfterCancel(document, to, stopAt) / NANOS_PER_MILLI

            assertTrue("$stopAt: $work ms", work < MOST_MILLIS_BETWEEN_REPORTS)
            assertFalse(to.exists())
        }
    }

    /**
     * How much work converting [document] into [to] does once Cancel is asked as it gets to
     * [stopAt], in its thread's own time ([workTime]).
     */
    private fun workAfterCancel(document: File, to: File, stopAt: Float): Long =
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { converting ->
            runBlocking {
                val reached = CompletableDeferred<Unit>()
                val asked = CountDownLatch(1)
                var cancelledAt = 0L
                val conversion = launch {
                    BookConverter(converting).convert(document, BookFormat.Epub, to) {
                        // It waits there for Cancel, so only what it does after Cancel counts.
                        if (it >= stopAt && reached.complete(Unit)) {
                            asked.await()
                            cancelledAt = workTime()
                        }
                    }
                }
                reached.await()
                conversion.cancel()
                asked.countDown()
                conversion.join()
                withContext(converting) { workTime() } - cancelledAt
            }
        }

    @Test
    fun `a drawing past what a document keeps leaves its words, without being made in full`() {
        val guide = folder.newFolder()
        // Each & is written as &amp;, so a few megabytes make drawings of 15 MB, and one of 12 MB.
        File(guide, "a.svg").writeText(ampersands(3_000_000))
        File(guide, "b.svg").writeText(ampersands(3_000_000))
        File(guide, "c.svg").writeText(ampersands(2_400_000))
        fun read(markdown: String) =
            DocumentConverter.readMarkdown(Samples.text(File(guide, "Guide.md"), markdown))

        val alone = allocatedBy { read("![Coastline](c.svg)") }
        val two = allocatedBy { read("![A](a.svg) ![B](b.svg)") }
        lateinit var web: WebBook
        val three = allocatedBy { web = read("![A](a.svg) ![B](b.svg) ![Coastline](c.svg)") }

        assertEquals(2, web.resources.size)
        assertTrue(web.chapters.single().body, web.chapters.single().body.contains("Coastline"))
        assertTrue("${three - two} bytes, of $alone", three - two < alone / 2)
    }

    /** A drawing of [count] ampersands. */
    private fun ampersands(count: Int): String =
        """<svg xmlns="http://www.w3.org/2000/svg"><text y="10">${"&".repeat(count)}</text></svg>"""

    @Test
    fun `a drawing with more elements than a drawing can have leaves its words`() {
        val svg = "<svg>" + "<rect/>".repeat(MAX_DRAWING_ELEMENTS) + "</svg>"

        val web = withDrawing(svg)

        assertTrue(web.resources.isEmpty())
        assertTrue(web.chapters.single().body, web.chapters.single().body.contains("Map"))
    }

    @Test
    fun `a drawing that would be written bigger than a file of a book can be leaves its words`() {
        // Each & is written as &amp;, five times as long.
        val svg = "<svg><text>" + "&".repeat(MAX_ENTRY_BYTES / 4) + "</text></svg>"

        val web = withDrawing(svg)

        assertTrue(web.resources.isEmpty())
        assertTrue(web.chapters.single().body, web.chapters.single().body.contains("Map"))
    }

    /** A drawing of 12 MB, a map's 20,000 paths. */
    private fun bigDrawing(): String {
        val d = "M0 0 " + (1..85).joinToString(" ") { "L$it ${it * 2}" }
        return """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 200 200">""" +
            """<path d="$d" fill="#336699"/>""".repeat(20_000) +
            "</svg>"
    }

    /** A page with a 9 MB style sheet. */
    private fun bigSheetPage(): String {
        val sheet = (1..200_000).joinToString("\n") { ".c$it { color: #123456; fill: url(#g) }" }
        return "<html><head><style>$sheet</style></head><body><p>x</p></body></html>"
    }
}

/**
 * The most work between reports of how far a conversion has got, past which Cancel waits too long
 * for one: a second, as a phone is slower, for what takes a few hundredths of that here.
 */
private const val MOST_MILLIS_BETWEEN_REPORTS = 1000L

/** How many words are in a paragraph of a thousand characters. */
private const val PARAGRAPH_WORDS = 200

/**
 * How much work the thread it's called on has done, in nanoseconds of its own time: a machine busy
 * with other work, or the JVM collecting garbage, doesn't make it look slower.
 */
private fun workTime(): Long = ManagementFactory.getThreadMXBean().currentThreadCpuTime

private const val NANOS_PER_MILLI = 1_000_000L

/** How far a conversion has got once its page is parsed, and once it starts packing the book. */
private const val PARSED = 0.35f
private const val PACKING = 0.9f
