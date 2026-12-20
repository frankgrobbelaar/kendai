package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.KindleFile
import io.github.frankgrobbelaar.kendai.library.KindleRecords
import io.github.frankgrobbelaar.kendai.library.KindleSamples
import java.io.File
import java.util.zip.ZipFile
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class KindleConverterTest {
    @get:Rule val folder = TemporaryFolder()

    private fun file(name: String) = File(folder.root, name)

    private fun mobiBook(source: File): WebBook =
        KindleFile.open(source).use { MobiConverter(it, it.first, "Fallback").read() }

    private fun kf8Book(source: File): WebBook =
        KindleFile.open(source).use { Kf8Converter(it, checkNotNull(it.kf8), "Fallback").read() }

    /** The contents as lines of their titles and places, indented under the line they're in. */
    private fun outline(lines: List<ContentsLine>, depth: Int = 0): List<String> =
        lines.flatMap { line ->
            listOf("  ".repeat(depth) + "${line.title} > ${line.href}") +
                outline(line.children, depth + 1)
        }

    @Test
    fun `an older MOBI book becomes chapters at its page breaks, its links made paths`() {
        val places = KindleSamples.mobi(file("Tale.mobi"))

        val book = mobiBook(file("Tale.mobi"))

        assertEquals(listOf("1", "Chapter One", "Chapter Two"), book.chapters.map { it.title })
        val (contents, one, two) = book.chapters.map { it.body }
        assertTrue(
            contents,
            contents.contains("""<a href="chapter-002.xhtml#filepos${places.one}">One</a>"""),
        )
        assertTrue(
            contents,
            contents.contains("""<a href="chapter-003.xhtml#filepos${places.two}">Two</a>"""),
        )
        assertFalse(contents, "guide" in contents || "filepos=" in contents)
        assertTrue(one, one.startsWith("""<a id="filepos${places.one}"></a><h2>Chapter One</h2>"""))
        assertTrue(one, one.contains("Café and “quotes”, again. ".repeat(160)))
        assertTrue(
            two,
            two.contains("""<a href="chapter-002.xhtml#filepos${places.one}">back to one</a>"""),
        )
        assertEquals(
            listOf(
                "Chapter One > chapter-002.xhtml#filepos${places.one}",
                "  A place > chapter-002.xhtml#filepos${places.here}",
                "Chapter Two > chapter-003.xhtml#filepos${places.two}",
            ),
            outline(book.contents),
        )
    }

    @Test
    fun `an older MOBI book heeds Cancel as its long text is looked through for links`() {
        val book = file("Long Tale.mobi")
        KindleSamples.mobi(book, text = KindleSamples.mobiText(paragraphs = LONG_PARAGRAPHS))
        var read = false

        val stopped =
            KindleFile.open(book).use { kindle ->
                runCatching {
                    MobiConverter(kindle, kindle.first, "Fallback").read { done ->
                        // Cancelled once the whole text has been read.
                        if (read) throw CancellationException("Cancelled")
                        read = done == 1f
                    }
                }
                    .exceptionOrNull()
            }

        assertTrue("$stopped", stopped is CancellationException)
    }

    @Test(timeout = 30_000)
    fun `an older MOBI book whose text starts many guides it never ends converts at once`() {
        val starts = "<!-- ${"<guide ".repeat(STARTS)}-->"
        val text = KindleSamples.mobiText().replace("<p>Contents", "$starts<p>Contents")
        KindleSamples.mobi(
            file("Starts.mobi"),
            compression = KindleRecords.UNCOMPRESSED,
            text = text,
        )

        val book = mobiBook(file("Starts.mobi"))

        assertEquals(listOf("1", "Chapter One", "Chapter Two"), book.chapters.map { it.title })
    }

    @Test
    fun `Mobipocket's own markup becomes the web's`() {
        val places = KindleSamples.mobi(file("Tale.mobi"))

        val one = mobiBook(file("Tale.mobi")).chapters[1].body

        // A paragraph's height and width are its space above and its indent; </br> is no
        // second break; an empty anchor written the XML way holds nothing after it.
        assertTrue(
            one,
            one.contains(
                """<p style="margin-top: 1em; text-indent: 2em">A dark night.<br />Stormy.</p>"""
            ),
        )
        assertTrue(
            one,
            one.contains(
                """<a name="here" id="here"></a>A place to come back to, <a href="chapter-002.xhtml#here">here</a>."""
            ),
        )
        assertTrue(
            one,
            one.contains("""<img src="images/image-${"%05d".format(places.picture)}.png" />"""),
        )
        assertFalse(one, "recindex" in one || "mbp:" in one)
    }

    @Test
    fun `an older MOBI book's details and cover come from its headers`() {
        val places = KindleSamples.mobi(file("Tale.mobi"))

        val book = mobiBook(file("Tale.mobi"))

        assertEquals("A Tale of Two Cities", book.details.title)
        assertEquals(listOf("Charles Dickens", "Hablot K. Browne"), book.details.authors)
        // Its language only as Windows numbers it: French, in Belgium.
        assertEquals("fr", book.details.language)
        assertEquals("urn:isbn:9780141439600", book.details.identifier)
        assertEquals("1859", book.details.date)
        assertEquals("images/image-${"%05d".format(places.picture)}.png", book.cover?.name)
        // The first page doesn't show the cover, so it gets a page of its own.
        assertTrue(book.coverPage)
    }

    @Test
    fun `a MOBI book wrapped in one element is still divided at its page breaks`() {
        val text = KindleSamples.mobiText(wrapper = "<font size=\"3\">")
        val places = KindleSamples.mobi(file("Wrapped.mobi"), text = text)

        val book = mobiBook(file("Wrapped.mobi"))

        assertEquals(listOf("1", "Chapter One", "Chapter Two"), book.chapters.map { it.title })
        val (contents, one, two) = book.chapters.map { it.body }
        assertTrue(
            contents,
            contents.startsWith(
                """<font size="3"><a id="filepos${places.contents}"></a><p>Contents</p>"""
            ),
        )
        assertTrue(
            one,
            one.startsWith(
                """<font size="3"><a id="filepos${places.one}"></a><h2>Chapter One</h2>"""
            ),
        )
        assertTrue(
            two,
            two.contains("""<a href="chapter-002.xhtml#filepos${places.one}">back to one</a>"""),
        )
    }

    @Test
    fun `a long chapter in an element wrapping the whole book is split, its id kept once`() {
        val text =
            KindleSamples.mobiText(wrapper = """<font id="book" size="3">""", paragraphs = 30)
        val places =
            KindleSamples.mobi(
                file("Long.mobi"),
                compression = KindleRecords.UNCOMPRESSED,
                text = text,
            )

        val book = mobiBook(file("Long.mobi"))

        assertEquals(
            listOf("1", "Chapter One", "A place", "Chapter Two"),
            book.chapters.map { it.title },
        )
        val (first, rest) = book.chapters.map { it.body }.let { it.first() to it.drop(1) }
        assertTrue(first, first.startsWith("""<font id="book" size="3">"""))
        assertTrue(rest.all { it.startsWith("""<font size="3">""") })
        assertEquals(
            listOf(
                "Chapter One > chapter-002.xhtml#filepos${places.one}",
                "  A place > chapter-003.xhtml#filepos${places.here}",
                "Chapter Two > chapter-004.xhtml#filepos${places.two}",
            ),
            outline(book.contents),
        )
    }

    @Test
    fun `a MOBI book whose contents can't be read takes them from its contents page`() {
        val places = KindleSamples.mobi(file("Damaged.mobi"), damagedContents = true)

        val book = mobiBook(file("Damaged.mobi"))

        assertEquals(listOf("1", "Chapter One", "Chapter Two"), book.chapters.map { it.title })
        assertEquals(
            listOf(
                "One > chapter-002.xhtml#filepos${places.one}",
                "Two > chapter-003.xhtml#filepos${places.two}",
            ),
            outline(book.contents),
        )
    }

    @Test
    fun `contents nested deeper than 16 levels stop there`() {
        KindleSamples.mobi(file("Deep.mobi"), nested = 3_000)
        val epub = file("Deep.epub")

        val lines = outline(mobiBook(file("Deep.mobi")).contents)
        KindleConverter.write(file("Deep.mobi"), epub) {}

        assertEquals(3_003, lines.size)
        assertEquals(15, lines.maxOf { line -> line.takeWhile { it == ' ' }.length / 2 })
        assertTrue(epub.length() > 0)
    }

    @Test
    fun `a MOBI book's text is read uncompressed too`() {
        KindleSamples.mobi(file("Plain.mobi"), compression = KindleRecords.UNCOMPRESSED)

        assertEquals(3, mobiBook(file("Plain.mobi")).chapters.size)
    }

    @Test
    fun `a book compressed with HUFF CDIC reads`() {
        val phrases =
            listOf(
                "<html><head></head><body>",
                "<p>It was the best of times.</p>",
                "<mbp:pagebreak/>",
                "<p>It was the worst of times.</p>",
                "</body></html>",
                "<p>It was ",
                "the age of wisdom.</p>",
                "",
                "",
                "",
            )
        val bytes = phrases.map { it.toByteArray() }
        val nested = KindleRecords.Dictionary(bytes).encode(listOf(5, 6))
        val dictionary = KindleRecords.Dictionary(bytes.dropLast(1) + listOf(nested)) { it != 9 }
        val text = listOf(0, 1, 9, 2, 3, 4)
        val plain = text.joinToString("") { if (it == 9) phrases[5] + phrases[6] else phrases[it] }
        val records =
            KindleRecords.textRecords(plain.toByteArray(), 0b11) { dictionary.encode(text) }
        val headers =
            KindleRecords.headers(
                textLength = plain.length,
                textRecords = records.size,
                compression = KindleRecords.HUFF_CDIC,
                huffman = 1 + records.size,
                huffmanCount = 1 + dictionary.cdics.size,
                extraFlags = 0b11,
            )
        val source = file("Times.mobi")
        source.writeBytes(
            KindleRecords.database(
                listOf(headers) + records + listOf(dictionary.huff) + dictionary.cdics
            )
        )

        val book = mobiBook(source)

        assertEquals(
            listOf(
                "<p>It was the best of times.</p><p>It was the age of wisdom.</p>",
                "<p>It was the worst of times.</p>",
            ),
            book.chapters.map { it.body },
        )
    }

    @Test
    fun `a KF8 book's files are put back together, its kindle links made paths`() {
        KindleSamples.azw3(file("Two.azw3"))

        val book = kf8Book(file("Two.azw3"))

        val picture = book.resources.single { it.name.startsWith("images/") }.name
        val part = KindleSamples.SECOND_PART
        assertEquals(listOf("One", "Two"), book.chapters.map { it.title })
        val (one, two) = book.chapters
        assertEquals("""<link href="flow-1.css" rel="stylesheet" type="text/css"/>""", one.head)
        assertEquals(
            """<h1 id="kindle-0-0">Chapter One</h1><p>On to <a href="chapter-002.xhtml#two">two</a>, """ +
                """or to <a href="chapter-002.xhtml#kindle-1-$part">its second part</a>.""" +
                """<img src="$picture" alt=""/></p>""",
            one.body,
        )
        assertTrue(two.body, two.body.contains("""<p id="kindle-1-$part" class="second">"""))
        // An SVG picture is put in the page, as one shown as a picture can't show its own.
        assertTrue(
            two.body,
            two.body.contains("""<image width="1" height="1" xlink:href="$picture"/></svg>"""),
        )
        assertEquals(
            listOf(
                "Chapter One > chapter-001.xhtml#kindle-0-0",
                "Chapter Two > chapter-002.xhtml#two",
                "  The second part > chapter-002.xhtml#kindle-1-$part",
            ),
            outline(book.contents),
        )
    }

    @Test
    fun `a KF8 book's styles and fonts come along`() {
        KindleSamples.azw3(file("Two.azw3"))

        val book = kf8Book(file("Two.azw3"))

        val styles = book.resources.single { it.name == "flow-1.css" }
        val font = book.resources.single { it.name.startsWith("fonts/") }
        assertEquals("text/css", styles.mediaType)
        assertTrue(styles.read().decodeToString().contains("src: url(${font.name}) }"))
        assertEquals("font/ttf", font.mediaType)
        assertArrayEquals(KindleSamples.FONT, font.read())
    }

    @Test
    fun `a KF8 book with a font that can't be read converts without it`() {
        KindleSamples.azw3(file("Fontless.azw3"), damagedFont = true)

        val book = kf8Book(file("Fontless.azw3"))

        assertEquals(listOf("One", "Two"), book.chapters.map { it.title })
        assertTrue(book.resources.none { it.name.startsWith("fonts/") })
    }

    @Test
    fun `characters XML refuses go from a KF8 book's pages, written as references too`() {
        val extra = "<p>Form\u000Cfeeds&#xC; and &#12;, gone; &#x41; stays.</p>"
        KindleSamples.azw3(file("Odd.azw3"), extra = extra)

        val two = kf8Book(file("Odd.azw3")).chapters[1]

        assertTrue(two.body, two.body.contains("<p>Formfeeds and , gone; &#x41; stays.</p>"))
        // The rest of the page is as the book has it, not repaired.
        assertTrue(
            two.body,
            two.body.contains("""<p id="kindle-1-${KindleSamples.SECOND_PART}" class="second">"""),
        )
    }

    @Test
    fun `a KF8 book's details come from its EXTH records, its id from its text`() {
        val exth =
            listOf(
                KindleRecords.text(503, "Manga"),
                KindleRecords.text(122, "true"),
                KindleRecords.text(527, "rtl"),
                KindleRecords.number(201, 0),
            )
        KindleSamples.azw3(file("Two.azw3"))
        KindleSamples.azw3(file("Manga.azw3"), exth)

        val two = kf8Book(file("Two.azw3"))
        val manga = kf8Book(file("Manga.azw3"))

        assertEquals("Two Files", two.details.title)
        assertEquals(listOf("Ada Lovelace"), two.details.authors)
        assertEquals("fr", two.details.language)
        assertTrue(two.details.identifier, two.details.identifier.startsWith("urn:uuid:"))
        assertEquals(two.details.identifier, kf8Book(file("Two.azw3")).details.identifier)
        assertFalse(two.details.fixedLayout || two.details.rightToLeft)
        assertTrue(manga.details.fixedLayout && manga.details.rightToLeft)
        // The first page shows the cover already.
        assertFalse(two.coverPage)
    }

    @Test
    fun `a book for older and newer Kindles alike is read from its newer part`() {
        for (resources in KindleSamples.Resources.entries) {
            val epub = file("Both-$resources.epub")

            KindleConverter.write(
                KindleSamples.combo(file("Both-$resources.mobi"), resources),
                epub,
            ) {}

            ZipFile(epub).use { zip ->
                val names = zip.entries().toList().map { it.name }
                val one = zip.getInputStream(zip.getEntry("OEBPS/chapter-001.xhtml")).readBytes()
                assertTrue(one.decodeToString().contains("<h1 id=\"kindle-0-0\">Chapter One</h1>"))
                assertFalse(names.toString(), "OEBPS/chapter-003.xhtml" in names)
                assertEquals(1, names.count { it.startsWith("OEBPS/images/") })
                val font = names.single { it.startsWith("OEBPS/fonts/") }
                assertArrayEquals(
                    KindleSamples.FONT,
                    zip.getInputStream(zip.getEntry(font)).readBytes(),
                )
            }
        }
    }

    @Test
    fun `a book locked with DRM says so, and leaves nothing behind`() {
        KindleSamples.mobi(file("Locked.mobi"), encryption = 2)
        val kfx =
            file("Locked.azw").apply {
                writeBytes("êDRMIONî".toByteArray(Charsets.ISO_8859_1) + ByteArray(64))
            }

        for (source in listOf(file("Locked.mobi"), kfx)) {
            val to = file("${source.name}.epub")
            val failure =
                assertThrows(ConvertException::class.java) {
                    runBlocking { BookConverter().convert(source, BookFormat.Epub, to) }
                }

            assertEquals(ConvertFailure.Locked, failure.why)
            assertFalse(to.exists())
        }
    }

    @Test
    fun `a file that isn't a Kindle book is damaged`() {
        val odd = file("Odd.mobi").apply { writeText("Not a Kindle book, though it says it is.") }

        val failure =
            assertThrows(ConvertException::class.java) {
                runBlocking { BookConverter().convert(odd, BookFormat.Epub, file("Odd.epub")) }
            }

        assertEquals(ConvertFailure.Damaged, failure.why)
    }
}

/** As many of a sample MOBI's long paragraphs as make more than 64K characters to look through. */
private const val LONG_PARAGRAPHS = 20

/** Tags started and never ended: enough that reading on from each to the end would take minutes. */
private const val STARTS = 300_000
