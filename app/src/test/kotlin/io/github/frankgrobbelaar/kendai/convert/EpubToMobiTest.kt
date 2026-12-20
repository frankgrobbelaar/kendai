package io.github.frankgrobbelaar.kendai.convert

import android.graphics.Color
import io.github.frankgrobbelaar.kendai.convert.EpubSamples.Page
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.KindleFile
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.jsoup.Jsoup
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * EPUBs turned into MOBIs and read back through kendai's own way of reading them: there's no
 * Kindle, nor any other reader, to check them against.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EpubToMobiTest {
    @get:Rule val folder = TemporaryFolder()

    private fun file(name: String) = File(folder.root, name)

    private fun mobiOf(epub: File): File =
        file("${epub.nameWithoutExtension}.mobi").also { EpubToMobi.write(epub, it) {} }

    /** The MOBI made from [epub], read as an EPUB again, its pictures read before it's closed. */
    private fun readBack(epub: File): WebBook =
        KindleFile.open(mobiOf(epub)).use { kindle ->
            val book = MobiConverter(kindle, kindle.first, "Fallback").read()
            val resources = book.resources.map { Resource(it.name, it.mediaType, it.read()) }
            WebBook(
                book.details,
                book.chapters,
                resources,
                book.contents,
                resources.find { it.name == book.cover?.name },
                book.coverPage,
            )
        }

    private fun textOf(chapter: Chapter) = Jsoup.parse(chapter.body).text()

    /** The contents as lines of their titles, indented under the line they're in. */
    private fun outline(lines: List<ContentsLine>, depth: Int = 0): List<String> = lines.flatMap {
        listOf("  ".repeat(depth) + it.title) + outline(it.children, depth + 1)
    }

    /** Every line of the contents, each before the lines under it. */
    private fun flat(lines: List<ContentsLine>): List<ContentsLine> = lines.flatMap {
        listOf(it) + flat(it.children)
    }

    private fun WebBook.text(): String = chapters.joinToString(" ") { textOf(it) }

    private fun WebBook.pictureOf(chapter: Chapter): List<ByteArray> =
        Jsoup.parse(chapter.body).select("img[src]").map { img ->
            resources.single { it.name == img.attr("src") }.read()
        }

    private val tale =
        listOf(
            Page("one.xhtml", "<h1>Chapter One</h1><p>It was a <b>dark</b> night.</p>"),
            Page("two.xhtml", "<h1 id='top'>Chapter Two</h1><p>Morning came.</p>"),
        )

    @Test
    fun `an EPUB's details, chapters and contents come back through the reader`() {
        val epub =
            EpubSamples.write(
                file("Tale.epub"),
                chapters =
                    listOf(
                        Page(
                            "one.xhtml",
                            "<h1>Chapter One</h1><p>It was a <b>dark</b>, <i>stormy</i> and " +
                                "<u>cold</u> night.<br/>Rain fell.</p><ul><li>First</li><li>Second</li></ul>" +
                                "<blockquote><p>Quoted words.</p></blockquote>",
                        ),
                        Page(
                            "two.xhtml",
                            "<h1 id='top'>Chapter Two</h1><p>Morning came. " +
                                "<a href='one.xhtml#start'>Back</a></p>",
                        ),
                    ),
                contents =
                    "<li><a href='one.xhtml'>The Night</a></li>" +
                        "<li><a href='two.xhtml#top'>The Morning</a></li>",
                metadata =
                    "<dc:publisher>Analytical Press</dc:publisher><dc:date>1843-10-01</dc:date>" +
                        "<dc:description>Notes on a tale.</dc:description>" +
                        "<dc:identifier opf:scheme='ISBN'>978-0-14-044913-6</dc:identifier>",
            )

        val book = readBack(epub)

        assertEquals("A Tale", book.details.title)
        assertEquals(listOf("Ada Lovelace"), book.details.authors)
        assertEquals("en", book.details.language)
        assertEquals("Analytical Press", book.details.publisher)
        assertEquals("1843-10-01", book.details.date)
        assertEquals("Notes on a tale.", book.details.description)
        assertEquals("urn:isbn:9780140449136", book.details.identifier)
        // The contents page, then each chapter, whole and in order.
        assertEquals(listOf("The Night", "The Morning"), book.contents.map { it.title })
        val (contents, one, two) = book.chapters
        assertEquals("Contents The Night The Morning", textOf(contents))
        assertEquals(
            "Chapter One It was a dark, stormy and cold night. Rain fell. First Second Quoted words.",
            textOf(one),
        )
        assertEquals("Chapter Two Morning came. Back", textOf(two))
        assertTrue(one.body, one.body.contains("<b>dark</b>") && one.body.contains("<i>stormy</i>"))
        assertTrue(one.body, one.body.contains("<u>cold</u> night.<br />Rain fell."))
        assertTrue(one.body, one.body.contains("<li>First</li>"))
        assertTrue(one.body, one.body.contains("<blockquote><p>Quoted words.</p></blockquote>"))
        assertEquals(3, book.chapters.size)
    }

    /** The chapter a link's `href` lands in, with the heading it lands just before. */
    private fun landing(book: WebBook, href: String): Pair<Int, String> {
        val chapter = book.chapters.indexOfFirst { href.startsWith(it.name) }
        val target = href.substringAfter('#')
        val body = Jsoup.parse(book.chapters[chapter].body)
        val anchor = body.getElementById(target) ?: error("No anchor $target in $href")
        return chapter to (anchor.nextElementSibling()?.text() ?: anchor.text())
    }

    @Test
    fun `links and the contents land where they pointed`() {
        val epub =
            EpubSamples.write(
                file("Linked.epub"),
                chapters =
                    listOf(
                        Page(
                            "one.xhtml",
                            "<h1>One</h1><p id='note'>A note.</p>" +
                                "<p><a href='two.xhtml#deep'>to the deep</a>, " +
                                "<a href='two.xhtml'>to two</a>, <a href='#note'>to the note</a>, " +
                                "<a href='https://example.com/x?a=1&amp;b=2'>outside</a>, " +
                                "<a href='missing.xhtml'>nowhere</a>.</p>",
                        ),
                        Page(
                            "two.xhtml",
                            "<h1>Two</h1><p>Before.</p><h2 id='deep'>The Deep</h2><p>Down.</p>",
                        ),
                    ),
                contents =
                    "<li><a href='one.xhtml'>One</a><ol><li><a href='one.xhtml#note'>Note</a></li></ol></li>" +
                        "<li><a href='two.xhtml#deep'>Deep</a></li>",
            )

        val book = readBack(epub)

        val one = Jsoup.parse(book.chapters[1].body)
        val links = one.select("a[href]").associate { it.text() to it.attr("href") }
        assertEquals("The Deep", landing(book, links.getValue("to the deep")).second)
        assertEquals("Two", landing(book, links.getValue("to two")).second)
        assertEquals(1 to "A note.", landing(book, links.getValue("to the note")))
        assertEquals("https://example.com/x?a=1&b=2", links.getValue("outside"))
        assertFalse(links.toString(), "nowhere" in links)
        assertTrue(one.text().contains("nowhere."))
        // The contents say the same, each line landing at its own place, nested as they were.
        assertEquals(listOf("One", "  Note", "Deep"), outline(book.contents))
        assertEquals(
            listOf(1 to "One", 1 to "A note.", 2 to "The Deep"),
            flat(book.contents).map { landing(book, it.href) },
        )
    }

    @Test
    fun `the characters kendai's marks are made of are left out, written as references too`() {
        val epub =
            EpubSamples.write(
                file("Marked.epub"),
                chapters =
                    listOf(
                        Page(
                            "one.xhtml",
                            "<p>Warning &#xE002; hot, <a href='#n&#xE000;'>to the note</a>.</p>" +
                                "<p><img src='images/plate.jpg' alt='a&#xE000;b'/>" +
                                "<a href='https://example.com/&#xE001;x'>outside</a></p>" +
                                "<p id='n&#xE000;'>The note.</p>",
                        )
                    ),
                pictures = mapOf("plate.jpg" to EpubSamples.jpeg(Color.BLUE)),
                contents = "<li><a href='one.xhtml'>One &#xE000;</a></li>",
                title = "A &#xE000; B",
            )

        val text = KindleFile.open(mobiOf(epub)).use { String(KindleText.read(it, it.first)) }
        val book = readBack(epub)

        // Where one was, in the title, the words, a picture's words and a link, it's left out.
        assertTrue(text, text.contains("<title>A  B</title>"))
        assertTrue(text, text.contains("Warning hot, "))
        assertTrue(text, text.contains("alt=\"ab\""))
        assertTrue(text, text.contains("<a href=\"https://example.com/x\">outside</a>"))
        val one = Jsoup.parse(book.chapters[1].body)
        val links = one.select("a[href]").associate { it.text() to it.attr("href") }
        assertEquals(1 to "The note.", landing(book, links.getValue("to the note")))
        assertEquals(listOf("One"), outline(book.contents))
    }

    @Test
    fun `the contents are indexed for a Kindle's Go to menu, nested as the book nests them`() {
        val epub =
            EpubSamples.write(
                file("Nested.epub"),
                chapters =
                    listOf(
                        Page(
                            "one.xhtml",
                            "<h1>Part One</h1><h2 id='a'>Chapter A</h2><p>A.</p>" +
                                "<h3 id='a1'>A scene</h3><p>Still A.</p>",
                        ),
                        Page("two.xhtml", "<h2>Chapter B</h2><p>B.</p>"),
                        Page("three.xhtml", "<h1>Part Two</h1><p>C.</p>"),
                    ),
                contents =
                    "<li><a href='one.xhtml'>Part One</a><ol>" +
                        "<li><a href='one.xhtml#a'>Chapter A</a>" +
                        "<ol><li><a href='one.xhtml#a1'>A scene</a></li></ol></li>" +
                        "<li><a href='two.xhtml'>Chapter B</a></li></ol></li>" +
                        "<li><a href='three.xhtml'>Part Two</a></li>",
            )

        val index =
            KindleFile.open(mobiOf(epub)).use { kindle ->
                KindleIndex.read(kindle, checkNotNull(kindle.first.ncx), kindle.first.encoding)
            }
        val book = readBack(epub)

        // A level at a time, so each line's children come together, as its first and last child
        // say: the parts, then their chapters, then the scene.
        val entries = index.entries
        assertEquals(
            listOf("Part One", "Part Two", "Chapter A", "Chapter B", "A scene"),
            entries.map { index.string(it.value(LABEL)) },
        )
        assertEquals(listOf("00", "01", "02", "03", "04"), entries.map { it.label })
        assertEquals(listOf(0, 0, 1, 1, 2), entries.map { it.value(DEPTH) })
        assertEquals(listOf(null, null, 0, 0, 2), entries.map { it.value(PARENT) })
        assertEquals(listOf(2, null, 4, null, null), entries.map { it.value(FIRST_CHILD) })
        assertEquals(listOf(3, null, 4, null, null), entries.map { it.value(LAST_CHILD) })
        // Each runs on over the lines under it, to the next that isn't: a part to the next part.
        val (one, two, a, b, scene) = entries.map { checkNotNull(it.value(START)) }
        val lengths = entries.map { checkNotNull(it.value(LENGTH)) }
        val (partOne, partTwo, chapterA, chapterB, aScene) = lengths
        assertEquals(
            listOf(two - one, b - a, two - b, b - scene),
            listOf(partOne, chapterA, chapterB, aScene),
        )
        // The last runs to the end of the book.
        assertTrue(partTwo > 0)
        // Read back, the contents are nested as they were, each line where it pointed.
        assertEquals(
            listOf("Part One", "  Chapter A", "    A scene", "  Chapter B", "Part Two"),
            outline(book.contents),
        )
        assertEquals(
            listOf(
                1 to "Part One",
                1 to "Chapter A",
                1 to "A scene",
                2 to "Chapter B",
                3 to "Part Two",
            ),
            flat(book.contents).map { landing(book, it.href) },
        )
    }

    @Test
    fun `a title too long for its label is cut between characters, not inside one`() {
        val long = "x".repeat(999) + "\uD83D\uDE00"
        val epub =
            EpubSamples.write(
                file("Long.epub"),
                chapters = listOf(Page("one.xhtml", "<p>One.</p>")),
                contents = "<li><a href='one.xhtml'>$long</a></li>",
            )

        val index =
            KindleFile.open(mobiOf(epub)).use { kindle ->
                KindleIndex.read(kindle, checkNotNull(kindle.first.ncx), kindle.first.encoding)
            }

        assertEquals("x".repeat(999), index.string(index.entries.single().value(LABEL)))
    }

    @Test
    fun `a book with no navigation gets contents from its headings`() {
        val book = readBack(EpubSamples.write(file("Bare.epub"), tale))

        assertEquals(listOf("Chapter One", "Chapter Two"), book.contents.map { it.title })
    }

    @Test
    fun `the cover and its thumbnail lead the pictures, and a book can have none`() {
        val cover = EpubSamples.jpeg(Color.RED)
        val plate = EpubSamples.jpeg(Color.BLUE)
        val epub =
            EpubSamples.write(
                file("Covered.epub"),
                chapters =
                    listOf(
                        Page(
                            "one.xhtml",
                            "<p>Look: <img src='images/plate.jpg' alt='A plate'/></p>",
                        )
                    ),
                pictures = mapOf("cover.jpg" to cover, "plate.jpg" to plate),
                cover = "cover.jpg",
            )

        val book = readBack(epub)

        assertArrayEquals(cover, book.cover?.read())
        val one = book.chapters.single()
        assertArrayEquals(plate, book.pictureOf(one).single())
        assertTrue(one.body, one.body.contains("""alt="A plate""""))
        assertEquals(2, book.resources.size)
        assertTrue(book.coverPage)

        val bare = readBack(EpubSamples.write(file("Bare.epub"), tale))
        assertNull(bare.cover)
        assertTrue(bare.resources.isEmpty())
    }

    @Test
    fun `a picture is shown once however often it's used, and PNGs become JPEGs`() {
        val epub =
            EpubSamples.write(
                file("Pictures.epub"),
                chapters =
                    listOf(
                        Page(
                            "one.xhtml",
                            "<p><img src='images/a.png'/> <img src='images/a.png'/></p>",
                        ),
                        Page(
                            "two.xhtml",
                            "<p><img src='images/a.png'/><img src='images/gone.png'/></p>",
                        ),
                    ),
                pictures = mapOf("a.png" to EpubSamples.png(Color.GREEN)),
            )

        val book = readBack(epub)

        assertEquals(1, book.resources.size)
        val picture = book.resources.single()
        assertEquals("image/jpeg", picture.mediaType)
        assertEquals(2, Jsoup.parse(book.chapters[0].body).select("img").size)
        assertEquals(1, Jsoup.parse(book.chapters[1].body).select("img").size)
    }

    @Test
    fun `200 pictures keep their order and their bytes`() {
        val pictures =
            (0 until 200).associate {
                "p$it.jpg" to EpubSamples.jpeg(Color.rgb(it, 255 - it, it * 7 % 256))
            }
        val body = pictures.keys.joinToString("") { "<p><img src='images/$it'/></p>" }
        val epub = EpubSamples.write(file("Many.epub"), listOf(Page("one.xhtml", body)), pictures)

        val book = readBack(epub)

        val shown = book.pictureOf(book.chapters.single())
        assertEquals(200, shown.size)
        pictures.values.forEachIndexed { i, bytes ->
            assertArrayEquals("picture $i", bytes, shown[i])
        }
    }

    @Test
    fun `the pictures wait in a file beside the book as it's written, and it goes after`() {
        val pictures =
            (0 until 20).associate { "p$it.jpg" to EpubSamples.jpeg(Color.rgb(it * 10, 0, 0)) }
        val body = pictures.keys.joinToString("") { "<p><img src='images/$it'/></p>" }
        val epub =
            EpubSamples.write(file("Spooled.epub"), listOf(Page("one.xhtml", body)), pictures)
        val to = file("Spooled.mobi")
        val spool = EpubToMobi.spoolFor(to)
        var spooled = 0L

        EpubToMobi.write(epub, to) { spooled = maxOf(spooled, spool.length()) }

        // Every picture was in the file, not in memory, until the book was written.
        assertEquals(pictures.values.sumOf { it.size }.toLong(), spooled)
        assertFalse(spool.exists())
        assertEquals(setOf("Spooled.epub", "Spooled.mobi"), folder.root.list().orEmpty().toSet())
    }

    @Test
    fun `a picture over the size limit is drawn again smaller, as a JPEG`() {
        val big = EpubSamples.noise(900)
        assertTrue(big.size > MobiPictures.LIMIT)
        val epub =
            EpubSamples.write(
                file("Big.epub"),
                listOf(Page("one.xhtml", "<p><img src='images/big.jpg'/></p>")),
                mapOf("big.jpg" to big),
            )

        val book = readBack(epub)

        val shown = book.pictureOf(book.chapters.single()).single()
        assertTrue("${shown.size} bytes", shown.size <= MobiPictures.LIMIT)
        assertEquals("image/jpeg", pictureTypeOf(shown))
    }

    @Test
    fun `an empty chapter leaves the others as they were`() {
        val epub =
            EpubSamples.write(
                file("Empty.epub"),
                listOf(
                    Page("one.xhtml", "<h1>One</h1><p>First.</p>"),
                    Page("blank.xhtml", "<p> </p><div></div>"),
                    Page("three.xhtml", "<h1>Three</h1><p>Third.</p><p></p>"),
                ),
                contents =
                    "<li><a href='blank.xhtml'>Blank</a></li><li><a href='three.xhtml'>Three</a></li>",
            )

        val book = readBack(epub)

        assertEquals("Contents Blank Three One First. Three Third.", book.text())
        // The line for the blank chapter lands where the next chapter starts.
        assertEquals(listOf("Blank", "Three"), book.contents.map { it.title })
        assertEquals(
            listOf(2 to "Three", 2 to "Three"),
            book.contents.map { landing(book, it.href) },
        )
    }

    @Test
    fun `right to left text comes back as it went in, and the book says it turns that way`() {
        val text = "שלום עולם، مرحبا بالعالم"
        val epub =
            EpubSamples.write(
                file("Rtl.epub"),
                listOf(Page("one.xhtml", "<p dir='rtl'>$text</p>")),
                spine = "page-progression-direction='rtl'",
            )

        val book = readBack(epub)

        assertEquals(text, textOf(book.chapters.last()))
        assertTrue(book.details.rightToLeft)
        assertFalse(readBack(EpubSamples.write(file("Ltr.epub"), tale)).details.rightToLeft)
    }

    @Test
    fun `a chapter of many records keeps every word, and characters split between records`() {
        val paragraph = "漢字とかなの文章、そして“quotes” and café. ".repeat(4)
        val body = (1..2500).joinToString("") { "<p>$it $paragraph</p>" }
        val epub = EpubSamples.write(file("Long.epub"), listOf(Page("one.xhtml", body)))

        val mobi = mobiOf(epub)

        val book = KindleFile.open(mobi).use { MobiConverter(it, it.first, "Fallback").read() }
        val expected = (1..2500).joinToString(" ") { "$it ${paragraph.trim()}" }
        assertEquals(
            expected,
            book.chapters.joinToString(" ") { textOf(it) }.removePrefix("Contents ").trim(),
        )
        KindleFile.open(mobi).use { assertTrue(it.first.textRecords > 100) }
    }

    /** The `encryption.xml` of a book whose files are encrypted by [algorithm]. */
    private fun encryption(algorithm: String): ByteArray =
        """<encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container"
            xmlns:enc="http://www.w3.org/2001/04/xmlenc#"><enc:EncryptedData>
            <enc:EncryptionMethod Algorithm="$algorithm"/></enc:EncryptedData></encryption>"""
            .toByteArray()

    @Test
    fun `a book locked with DRM or damaged fails as the other converters' do, leaving nothing`() {
        val locked =
            EpubSamples.write(
                file("Locked.epub"),
                tale,
                files =
                    mapOf(ENCRYPTION to encryption("http://www.w3.org/2001/04/xmlenc#aes128-cbc")),
            )
        val obfuscated =
            EpubSamples.write(
                file("Fonts.epub"),
                tale,
                files = mapOf(ENCRYPTION to encryption("http://www.idpf.org/2008/embedding")),
            )
        val notZip = file("Odd.epub").apply { writeText("Not an EPUB, though it says it is.") }
        val noSpine = EpubSamples.write(file("Hollow.epub"), emptyList())

        fun failure(source: File): ConvertFailure {
            val to = file("${source.name}.mobi")
            val e =
                assertThrows(ConvertException::class.java) {
                    runBlocking { BookConverter().convert(source, BookFormat.Mobi, to) }
                }
            assertFalse(to.exists())
            return e.why
        }

        assertEquals(ConvertFailure.Locked, failure(locked))
        assertEquals(ConvertFailure.Damaged, failure(notZip))
        assertEquals(ConvertFailure.Damaged, failure(noSpine))
        // Obfuscated fonts hide nothing, so the book converts.
        assertNotNull(readBack(obfuscated))
    }

    @Test
    fun `a book with more records than a MOBI can number is too big`() {
        val picture = EpubSamples.jpeg(Color.RED, 8)
        val pictures = (0 until 70_000).associate { "p$it.jpg" to picture }
        val body = pictures.keys.joinToString("") { "<img src='images/$it'/>" }
        val epub = EpubSamples.write(file("Pics.epub"), listOf(Page("one.xhtml", body)), pictures)
        val to = file("Pics.mobi")

        val failure =
            assertThrows(ConvertException::class.java) {
                runBlocking { BookConverter().convert(epub, BookFormat.Mobi, to) }
            }

        assertEquals(ConvertFailure.TooBig, failure.why)
        assertFalse(to.exists())
    }

    @Test
    fun `a picture too big to read is left out, and the book still converts`() {
        val epub =
            EpubSamples.write(
                file("Huge.epub"),
                listOf(Page("one.xhtml", "<p>Words.<img src='images/huge.jpg'/></p>")),
                mapOf("huge.jpg" to ByteArray(17 * 1024 * 1024)),
            )

        val book = readBack(epub)

        assertEquals("Words.", textOf(book.chapters.single()))
        assertTrue(book.resources.isEmpty())
    }

    @Test
    fun `a stray percent sign leaves a picture out and a link as its text`() {
        val epub =
            EpubSamples.write(
                file("Percent.epub"),
                listOf(
                    Page(
                        "one.xhtml",
                        "<p>Look <img src='images/50%.png'/> and <a href='50%.xhtml#x%'>here</a>.</p>",
                    )
                ),
            )

        val book = readBack(epub)

        assertEquals("Look and here.", textOf(book.chapters.single()))
        assertFalse(book.chapters.single().body, "href" in book.chapters.single().body)
    }

    @Test
    fun `percent-encoded fragments find their ids, in links and in the contents`() {
        val epub =
            EpubSamples.write(
                file("Encoded.epub"),
                listOf(
                    Page("one.xhtml", "<p><a href='two.xhtml#a%20b'>go</a></p>"),
                    Page("two.xhtml", "<h1>Two</h1><h2 id='a b'>Spaced</h2>"),
                ),
                contents =
                    "<li><a href='one.xhtml'>One</a></li><li><a href='two.xhtml#a%20b'>Spaced</a></li>",
            )

        val book = readBack(epub)

        val link =
            Jsoup.parse(book.chapters[1].body).select("a[href]").singleOrNull()?.attr("href")
                ?: error(book.chapters.joinToString("\n") { it.body })
        assertEquals("Spaced", landing(book, link).second)
        assertEquals("Spaced", landing(book, book.contents.last().href).second)
    }

    @Test
    fun `a picture turned by its EXIF orientation is drawn again`() {
        val turned = EpubSamples.oriented(EpubSamples.jpeg(Color.RED), 6)
        val epub =
            EpubSamples.write(
                file("Turned.epub"),
                listOf(Page("one.xhtml", "<p><img src='images/t.jpg'/></p>")),
                mapOf("t.jpg" to turned),
            )

        val book = readBack(epub)

        val shown = book.pictureOf(book.chapters.single()).single()
        assertFalse(JpegLook.needsRedrawing(shown))
    }

    @Test
    fun `Cancel while it's writing stops it and takes the file away`() {
        val epub = EpubSamples.write(file("Cancelled.epub"), tale)
        val to = file("Cancelled.mobi")

        val stopped = runBlocking {
            val job =
                launch(Dispatchers.IO) {
                    // Its own job, which exists before the conversion's first word, as a variable
                    // set after launch returns might not on a busy machine.
                    val self = coroutineContext.job
                    BookConverter().convert(epub, BookFormat.Mobi, to) {
                        // Past the text and its links, in the writing.
                        if (it > 0.6f) self.cancel()
                    }
                }
            job.join()
            job.isCancelled
        }

        assertTrue(stopped)
        assertFalse(to.exists())
        assertFalse(EpubToMobi.spoolFor(to).exists())
    }

    @Test
    fun `EPUBs, and only they, convert into MOBIs and AZW3s`() {
        val converter = BookConverter()

        assertEquals(listOf(BookFormat.Mobi, BookFormat.Azw3), converter.targetsOf(BookFormat.Epub))
        assertEquals(listOf(BookFormat.Epub), converter.targetsOf(BookFormat.Mobi))
        assertEquals(emptyList<BookFormat>(), converter.targetsOf(BookFormat.Cbz))
    }

    private companion object {
        const val ENCRYPTION = "META-INF/encryption.xml"
        const val START = 1
        const val LENGTH = 2
        const val LABEL = 3
        const val DEPTH = 4
        const val PARENT = 21
        const val FIRST_CHILD = 22
        const val LAST_CHILD = 23
    }
}
