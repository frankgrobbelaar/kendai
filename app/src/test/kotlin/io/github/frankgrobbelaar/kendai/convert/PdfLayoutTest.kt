package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.books.OutlineEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfLayoutTest {
    private fun text(page: Int, text: String, level: Int = 0) = PdfPart.Text(page, text, level)

    /** The chapters' bodies without the marks where each page starts, which most tests leave be. */
    private val PdfLayout.bodies: List<String>
        get() = chapters.map { it.body.replace(PAGE_MARK, "") }

    /** The contents as lines of their titles and places, indented under the line they're in. */
    private fun outline(lines: List<ContentsLine>, depth: Int = 0): List<String> =
        lines.flatMap { line ->
            listOf("  ".repeat(depth) + "${line.title} > ${line.href}") +
                outline(line.children, depth + 1)
        }

    @Test
    fun `chapters start where the outline says, at the heading it names on its page`() {
        val parts =
            listOf(
                text(0, "A Book", level = 1),
                text(1, "Contents"),
                text(2, "Chapter One", level = 2),
                text(2, "It begins."),
                text(3, "It carries on."),
                text(3, "A Part", level = 3),
                text(3, "Chapter Two", level = 2),
                text(3, "It goes on."),
                text(4, "Chapter Three", level = 2),
                text(5, "Chapter Four", level = 2),
                text(5, "It ends."),
            )
        val entries =
            listOf(
                OutlineEntry("Chapter One", 0, 2),
                OutlineEntry("A part", 1, 3),
                OutlineEntry("Chapter Two", 0, 3),
                OutlineEntry("Chapter Three", 0, 4),
                OutlineEntry("Chapter Four", 0, 5),
            )

        val layout = PdfLayout(parts, 6, entries, "Fallback")

        assertEquals(
            listOf("A Book", "Chapter One", "Chapter Two", "Chapter Three", "Chapter Four"),
            layout.chapters.map { it.title },
        )
        val (front, one, two) = layout.bodies
        assertEquals("<h1>A Book</h1>\n<p>Contents</p>\n", front)
        assertEquals(
            """
            <h2>Chapter One</h2>
            <p>It begins.</p>
            <p>It carries on.</p>
            <h3 id="part-6">A Part</h3>
            """
                .trimIndent() + "\n",
            one,
        )
        assertEquals("<h2>Chapter Two</h2>\n<p>It goes on.</p>\n", two)
        assertEquals(
            listOf(
                "Chapter One > chapter-002.xhtml",
                "  A part > chapter-002.xhtml#part-6",
                "Chapter Two > chapter-003.xhtml",
                "Chapter Three > chapter-004.xhtml",
                "Chapter Four > chapter-005.xhtml",
            ),
            outline(layout.contents),
        )
    }

    @Test
    fun `with few lines at the top of the outline, chapters start at the lines under them too`() {
        val parts =
            listOf(
                text(0, "The Book", level = 1),
                text(1, "Chapter 1", level = 2),
                text(1, "Words."),
                text(2, "Chapter 2", level = 2),
                text(2, "More words."),
            )
        val entries =
            listOf(
                OutlineEntry("The Book", 0, 0),
                OutlineEntry("Chapter 1", 1, 1),
                OutlineEntry("Chapter 2", 1, 2),
            )

        val layout = PdfLayout(parts, 3, entries, "Fallback")

        assertEquals(
            listOf("The Book", "Chapter 1", "Chapter 2"),
            layout.chapters.map { it.title },
        )
        assertEquals(
            listOf(
                "The Book > chapter-001.xhtml",
                "  Chapter 1 > chapter-002.xhtml",
                "  Chapter 2 > chapter-003.xhtml",
            ),
            outline(layout.contents),
        )
    }

    @Test
    fun `an outline line with nothing named on its page points at the page's first part`() {
        val parts = listOf(text(0, "One."), text(1, "Two."), text(3, "Four."))
        val entries = listOf(OutlineEntry("Second", 0, 1), OutlineEntry("Third", 0, 2))

        val layout = PdfLayout(parts, 4, entries, "Fallback")

        assertEquals(listOf("One.", "Second", "Third"), layout.chapters.map { it.title })
        assertEquals(
            listOf("Second > chapter-002.xhtml", "Third > chapter-003.xhtml"),
            outline(layout.contents),
        )
    }

    @Test
    fun `an outline that points at one part only leaves the chapters to the headings`() {
        val parts =
            listOf(
                text(0, "Chapter 1", level = 1),
                text(0, "Words."),
                text(1, "Chapter 2", level = 1),
                text(1, "The end."),
            )
        val entries = listOf(OutlineEntry("The Book", 0, 0), OutlineEntry("Start", 0, 0))

        val layout = PdfLayout(parts, 2, entries, "Fallback")

        assertEquals(listOf("Chapter 1", "Chapter 2"), layout.chapters.map { it.title })
        assertEquals(
            listOf("Chapter 1 > chapter-001.xhtml", "Chapter 2 > chapter-002.xhtml"),
            outline(layout.contents),
        )
    }

    @Test
    fun `without an outline, chapters start at the biggest headings that come more than once`() {
        val parts =
            listOf(
                text(0, "The Book", level = 1),
                text(1, "Chapter 1", level = 2),
                text(1, "Words."),
                text(2, "A section", level = 3),
                text(2, "More words."),
                text(3, "Chapter 2", level = 2),
                text(3, "The end."),
            )

        val layout = PdfLayout(parts, 4, emptyList(), "Fallback")

        assertEquals(
            listOf("The Book", "Chapter 1", "Chapter 2"),
            layout.chapters.map { it.title },
        )
        assertEquals(
            listOf(
                "Chapter 1 > chapter-002.xhtml",
                "  A section > chapter-002.xhtml#part-4",
                "Chapter 2 > chapter-003.xhtml",
            ),
            outline(layout.contents),
        )
    }

    @Test
    fun `a long chapter is split, its pieces named by their first words`() {
        val long = "Words and more words. ".repeat(1_500).trim()
        val parts = (0..3).map { text(it, "$it $long") }

        val layout = PdfLayout(parts, 4, emptyList(), "Fallback")

        assertEquals(2, layout.chapters.size)
        assertEquals("0 Words and more words. Words and more…", layout.chapters[0].title)
        assertEquals(3, layout.bodies[0].split("<p>").size - 1)
        assertTrue(layout.bodies[1].startsWith("<p>3 Words"))
        assertEquals(emptyList<ContentsLine>(), layout.contents)
    }

    @Test
    fun `a table is one, its cells made safe`() {
        val parts =
            listOf(
                text(0, "Prices."),
                PdfPart.Table(0, listOf(listOf("Fish & chips", "£3"), listOf("Tea", ""))),
            )

        val layout = PdfLayout(parts, 1, emptyList(), "Fallback")

        assertEquals(
            """
            <p>Prices.</p>
            <table><tr><td>Fish &amp; chips</td><td>£3</td></tr><tr><td>Tea</td><td></td></tr></table>
            """
                .trimIndent() + "\n",
            layout.bodies.single(),
        )
    }

    @Test
    fun `a figure is a picture of its own, which an equation's words describe`() {
        val parts =
            listOf(text(0, "It says:"), PdfPart.Figure(0, PdfBox(100f, 200f, 300f, 230f), "a < b"))

        val layout = PdfLayout(parts, 1, emptyList(), "Fallback")

        assertEquals(listOf("images/figure-0002.jpg"), layout.pictures.map { it.first })
        assertEquals(
            """
            <p>It says:</p>
            <div class="image"><img src="images/figure-0002.jpg" alt="a &lt; b"/></div>
            """
                .trimIndent() + "\n",
            layout.bodies.single(),
        )
    }

    @Test
    fun `where each page starts is marked, as EPUB marks a printed book's pages`() {
        val parts =
            listOf(
                text(0, "Chapter One", level = 1),
                text(0, "It begins."),
                text(1, "It carries on."),
                PdfPart.Picture(2),
                text(4, "Chapter Two", level = 1),
            )

        val layout = PdfLayout(parts, 5, emptyList(), "Fallback")

        val mark = { page: Int ->
            """<span id="page-$page" epub:type="pagebreak" role="doc-pagebreak" """ +
                """aria-label="$page"></span>"""
        }
        assertEquals(
            listOf(
                    """
                ${mark(1)}<h1>Chapter One</h1>
                <p>It begins.</p>
                ${mark(2)}<p>It carries on.</p>
                ${mark(3)}<div class="image"><img src="images/page-0003.jpg" alt=""/></div>
                """,
                    """
                ${mark(5)}<h1>Chapter Two</h1>
                """,
                )
                .map { it.trimIndent() + "\n" },
            layout.chapters.map { it.body },
        )
    }

    @Test
    fun `a page a paragraph carries on to is marked in it, where the page's text starts`() {
        val words = "It runs on over & past the page."
        val carried = PdfPart.Text(0, words, later = listOf(PdfPageStart(1, words.indexOf("past"))))
        val parts = listOf(carried, text(1, "Its own."), text(2, "The next."))

        val layout = PdfLayout(parts, 3, emptyList(), "Fallback")

        val mark = { page: Int -> PdfLayout.pageMark(page) }
        assertEquals(
            """
            ${mark(0)}<p>It runs on over &amp; ${mark(1)}past the page.</p>
            <p>Its own.</p>
            ${mark(2)}<p>The next.</p>
            """
                .trimIndent() + "\n",
            layout.chapters.single().body,
        )
    }

    @Test
    fun `a page shown as a picture is one, and text is made safe`() {
        val parts = listOf(text(0, "Fish & <chips>"), PdfPart.Picture(5))

        val layout = PdfLayout(parts, 6, emptyList(), "Fallback")

        assertEquals(listOf("images/page-0006.jpg"), layout.pictures.map { it.first })
        assertEquals(
            """
            <p>Fish &amp; &lt;chips&gt;</p>
            <div class="image"><img src="images/page-0006.jpg" alt=""/></div>
            """
                .trimIndent() + "\n",
            layout.bodies.single(),
        )
    }
}

private val PAGE_MARK = Regex("""<span id="page-\d+"[^>]*></span>""")
