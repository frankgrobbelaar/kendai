package io.github.frankgrobbelaar.kendai.convert

import android.graphics.Color
import io.github.frankgrobbelaar.kendai.convert.EpubSamples.Page
import io.github.frankgrobbelaar.kendai.library.KindleFile
import io.github.frankgrobbelaar.kendai.library.u16
import io.github.frankgrobbelaar.kendai.library.u32
import java.io.File
import java.security.MessageDigest
import java.util.Random
import org.jsoup.Jsoup
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * EPUBs turned into AZW3s, KF8 alone, and read back through kendai's own KF8 reader: there's no
 * Kindle, nor any other reader, to check them against.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EpubToAzw3Test {
    @get:Rule val folder = TemporaryFolder()

    private fun file(name: String) = File(folder.root, name)

    private fun azw3Of(epub: File): File =
        file("${epub.nameWithoutExtension}.azw3").also { EpubToAzw3.write(epub, it) {} }

    /** The AZW3 made from [epub], read as an EPUB again, its files read before it's closed. */
    private fun readBack(epub: File): WebBook =
        KindleFile.open(azw3Of(epub)).use { kindle ->
            val book = Kf8Converter(kindle, checkNotNull(kindle.kf8), "Fallback").read()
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

    private fun WebBook.resource(name: String): Resource = resources.single { it.name == name }

    /** The style sheets [chapter] links to, in order, as the book has them. */
    private fun WebBook.stylesOf(chapter: Chapter): List<String> =
        Jsoup.parse(chapter.head).select("link[rel=stylesheet]").map {
            String(resource(it.attr("href")).read())
        }

    /** The contents as lines of their titles, indented under the line they're in. */
    private fun outline(lines: List<ContentsLine>, depth: Int = 0): List<String> = lines.flatMap {
        listOf("  ".repeat(depth) + it.title) + outline(it.children, depth + 1)
    }

    /** The chapter a link's `href` lands in, with the text of the element it lands on. */
    private fun landing(book: WebBook, href: String): Pair<Int, String> {
        val chapter = book.chapters.indexOfFirst { href.substringBefore('#') == it.name }
        val body = Jsoup.parse(book.chapters[chapter].body)
        val target = href.substringAfter('#', "")
        if (target.isEmpty()) return chapter to body.text()
        val element = body.getElementById(target) ?: error("No place $target in $href")
        return chapter to element.text()
    }

    private val cover = EpubSamples.jpeg(Color.RED)
    private val plate = EpubSamples.jpeg(Color.BLUE)

    /** A TrueType font, as far as its first bytes say, and longer than what's obfuscated. */
    private val font = byteArrayOf(0, 1, 0, 0) + ByteArray(2000).also { Random(7).nextBytes(it) }

    private val css =
        """
        p.note { color: #800; }
        @font-face { font-family: Kendai; src: url("../fonts/kendai.ttf"); }
        body { font-family: Kendai; }
        .plate { background: url(../images/plate.jpg) no-repeat; }
        """
            .trimIndent()

    /** A book with a style sheet, a font obfuscated as the IDPF says, pictures and contents. */
    private fun styled(name: String = "Styled.epub"): File =
        EpubSamples.write(
            file(name),
            chapters =
                listOf(
                    Page(
                        "one.xhtml",
                        "<h1>One</h1><p class='note' id='n'>A note.</p>" +
                            "<p class='plate'><img src='images/plate.jpg' alt='Plate'/></p>" +
                            "<p><a href='two.xhtml#deep'>to the deep</a>, " +
                            "<a href='#n'>to the note</a>, <a href='two.xhtml#none'>to two</a>, " +
                            "<a href='missing.xhtml'>nowhere</a>, " +
                            "<a href='https://example.com/x?a=1&amp;b=2'>outside</a>.</p>",
                        head =
                            "<link rel='stylesheet' type='text/css' href='styles/book.css'/>" +
                                "<style>h1 { text-align: center; }</style>",
                    ),
                    Page(
                        "two.xhtml",
                        "<h1>Two</h1><p>Before.</p><h2 id='deep'>The Deep</h2><p>Down.</p>",
                        head = "<link rel='stylesheet' type='text/css' href='styles/book.css'/>",
                    ),
                ),
            pictures = mapOf("cover.jpg" to cover, "plate.jpg" to plate),
            cover = "cover.jpg",
            contents =
                "<li><a href='one.xhtml'>One</a><ol><li><a href='one.xhtml#n'>Note</a></li></ol>" +
                    "</li><li><a href='two.xhtml#deep'>Deep</a></li>",
            files =
                mapOf(
                    "OEBPS/styles/book.css" to css.toByteArray(),
                    "OEBPS/fonts/kendai.ttf" to idpfObfuscated(font, "urn:uuid:1"),
                    ENCRYPTION to encryption(IDPF, "OEBPS/fonts/kendai.ttf"),
                ),
        )

    @Test
    fun `a book reads back with its chapters, styles, fonts, pictures, links and contents`() {
        val book = readBack(styled())

        assertEquals("A Tale", book.details.title)
        assertEquals(listOf("Ada Lovelace"), book.details.authors)
        // Each file is a chapter, whole and in order, its own classes kept.
        val (one, two) = book.chapters
        assertEquals(2, book.chapters.size)
        assertEquals(
            "One A note. to the deep, to the note, to two, nowhere, outside.",
            textOf(one),
        )
        assertEquals("Two Before. The Deep Down.", textOf(two))
        assertTrue(one.body, one.body.contains("""<p class="note" id="n">A note.</p>"""))
        // The book's style sheet, and the page's own styles, each a sheet it links to.
        val (sheet, own) = book.stylesOf(one)
        assertEquals(listOf(sheet), book.stylesOf(two))
        assertTrue(sheet, sheet.contains("p.note { color: #800; }"))
        assertEquals("h1 { text-align: center; }", own)
        // The font, its obfuscation undone, and the pictures, as they were.
        val fontName = Regex("""url\(([^)]*)\)""").find(sheet.substringAfter("@font-face"))
        assertArrayEquals(font, book.resource(checkNotNull(fontName).groupValues[1]).read())
        val background = Regex("""url\(([^)]*)\)""").find(sheet.substringAfter(".plate"))
        assertArrayEquals(plate, book.resource(checkNotNull(background).groupValues[1]).read())
        val img = Jsoup.parse(one.body).selectFirst("img")
        assertArrayEquals(plate, book.resource(checkNotNull(img).attr("src")).read())
        assertEquals("Plate", img.attr("alt"))
        assertArrayEquals(cover, checkNotNull(book.cover).read())
        // Links land where they pointed: an id the book lacks at its chapter's start, a file
        // outside it nowhere, a page on the web as it was.
        val links = Jsoup.parse(one.body).select("a")
        assertEquals(1 to "The Deep", landing(book, links[0].attr("href")))
        assertEquals(0 to "A note.", landing(book, links[1].attr("href")))
        assertEquals(1, landing(book, links[2].attr("href")).first)
        assertFalse(links[3].hasAttr("href"))
        assertEquals("https://example.com/x?a=1&b=2", links[4].attr("href"))
        // The contents, nested as they were, each line where it pointed.
        assertEquals(listOf("One", "  Note", "Deep"), outline(book.contents))
        val flat = book.contents.flatMap { listOf(it) + it.children }
        assertEquals(listOf(0, 0, 1), flat.map { landing(book, it.href).first })
        assertEquals("A note.", landing(book, flat[1].href).second)
        assertEquals("The Deep", landing(book, flat[2].href).second)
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
                                "<p title='a&#xE001;b' id='n&#xE000;'>The note.</p>",
                        )
                    ),
                contents = "<li><a href='one.xhtml#n&#xE000;'>Note &#xE000;</a></li>",
            )

        val book = readBack(epub)

        val one = Jsoup.parse(book.chapters.single().body)
        assertEquals("Warning hot, to the note. The note.", one.text())
        assertEquals("ab", checkNotNull(one.selectFirst("p[title]")).attr("title"))
        val link = checkNotNull(one.selectFirst("a[href]")).attr("href")
        assertEquals(0 to "The note.", landing(book, link))
        assertEquals(listOf("Note"), outline(book.contents))
    }

    @Test
    fun `a chapter that's HTML is read as HTML, and one without a body keeps its words`() {
        val epub =
            EpubSamples.write(
                file("Html.epub"),
                chapters =
                    listOf(
                        Page(
                            "one.html",
                            "",
                            html =
                                "<!DOCTYPE html><html><head><title>One</title></head><body>" +
                                    "<p>a<br>b</p><p>x<img src='missing.jpg'>rest</p></body></html>",
                        ),
                        Page("two.html", "", html = "<html><p>No body.</p></html>"),
                    ),
            )

        val book = readBack(epub)
        val text =
            KindleFile.open(file("Html.azw3")).use {
                String(KindleText.read(it, checkNotNull(it.kf8)))
            }

        // The words after a line break are after it, not in it, and those after a picture the
        // book doesn't have stay when the picture goes.
        val one = Jsoup.parse(book.chapters[0].body)
        assertEquals(0, checkNotNull(one.selectFirst("br")).childNodeSize())
        assertEquals("a b xrest", one.text())
        assertEquals("No body.", textOf(book.chapters[1]))
        // Each page is written as XHTML, in its namespace.
        val pages = Regex("<html[^>]*>").findAll(text).map { it.value }.toList()
        assertEquals(2, pages.size)
        assertTrue(pages.toString(), pages.all { "xmlns=\"http://www.w3.org/1999/xhtml\"" in it })
    }

    @Test
    fun `a long chapter is cut into fragments a Kindle puts back in place`() {
        val paragraphs = (1..400).map { "Paragraph $it, “with quotes” and café, ünïcode too." }
        val body = "<div class='chapter'>" + paragraphs.joinToString("") { "<p>$it</p>" } + "</div>"
        val epub = EpubSamples.write(file("Long.epub"), listOf(Page("one.xhtml", body)))
        val azw3 = azw3Of(epub)

        KindleFile.open(azw3).use { kindle ->
            val part = checkNotNull(kindle.kf8)
            val skeletons = KindleIndex.read(kindle, checkNotNull(part.skeletons), part.encoding)
            val fragments = KindleIndex.read(kindle, checkNotNull(part.fragments), part.encoding)
            val count = fragments.entries.size
            assertTrue("$count fragments", count > 2)
            // One file, with all of them, as its skeleton says, twice, as real books say it.
            val skeleton = skeletons.entries.single()
            assertEquals("SKEL0000000000", skeleton.label)
            assertEquals(listOf(count, count), skeleton.values(1))
            val (start, length) = skeleton.values(6)
            assertEquals(listOf(start, length, start, length), skeleton.values(6))
            // Each goes in the chapter's <div>, one after another, numbered in order.
            var insert = checkNotNull(fragments.entries.first().label.toIntOrNull())
            var within = 0
            fragments.entries.forEachIndexed { i, fragment ->
                assertEquals(insert.toString().padStart(10, '0'), fragment.label)
                assertEquals(listOf(0), fragment.values(3))
                assertEquals(listOf(i), fragment.values(4))
                val (offset, size) = fragment.values(6)
                assertEquals(within, offset)
                assertTrue("$size bytes", size in 1..8192)
                val selector = checkNotNull(fragments.string(fragment.value(2)))
                assertTrue(selector, Regex("P-//\\*\\[@aid='[0-9A-V]+']").matches(selector))
                insert += size
                within += size
            }
        }
        val book = KindleFile.open(azw3).use { Kf8Converter(it, checkNotNull(it.kf8), "").read() }
        val chapter = Jsoup.parse(book.chapters.single().body)
        assertEquals(paragraphs, chapter.select("div.chapter > p").map { it.text() })
        // The aid attributes are the Kindle's, not the book's: the reader takes them out.
        assertFalse(book.chapters.single().body.contains("aid="))
    }

    @Test
    fun `record 0 says KF8, with its FDST, indexes and resources where they are`() {
        val azw3 = azw3Of(styled("Header.epub"))
        val bytes = azw3.readBytes()
        val count = bytes.u16(76)
        fun record(i: Int): ByteArray {
            val start = bytes.u32(78 + 8 * i).toInt()
            val end = if (i + 1 < count) bytes.u32(78 + 8 * (i + 1)).toInt() else bytes.size
            return bytes.copyOfRange(start, end)
        }
        val zero = record(0)

        // A MOBI header of 264 bytes for version 8, which it needs to be read, in UTF-8.
        assertEquals("MOBI", String(zero, 16, 4))
        assertEquals(264L, zero.u32(20))
        assertEquals(65001L, zero.u32(28))
        assertEquals(8L, zero.u32(36))
        assertEquals(8L, zero.u32(104))
        // The FDST says where the flows are: the files, the two style sheets.
        val fdst = record(zero.u32(192).toInt())
        assertEquals("FDST", String(fdst, 0, 4))
        assertEquals(3L, zero.u32(196))
        assertEquals(3L, fdst.u32(8))
        assertEquals(zero.u32(4), fdst.u32(12 + 8 * 2 + 4))
        // The fragments' index first after the text, then the skeletons', then the contents'.
        val textRecords = zero.u16(8)
        assertEquals(textRecords + 1L, zero.u32(80))
        assertEquals(textRecords + 1L, zero.u32(248))
        for (at in listOf(244, 248, 252)) {
            assertEquals("INDX", String(record(zero.u32(at).toInt()), 0, 4))
        }
        assertEquals(0xFFFFFFFFL, zero.u32(260))
        // FLIS, then FCIS as KF8 books have it, then the end.
        assertEquals("FLIS", String(record(zero.u32(208).toInt()), 0, 4))
        val fcis = record(zero.u32(200).toInt())
        assertEquals("FCIS", String(fcis, 0, 4))
        assertEquals(52, fcis.size)
        assertEquals(zero.u32(4), fcis.u32(20))
        assertEquals(count - 1, zero.u32(200).toInt() + 1)
        // The resources, as the book first names them: the cover, its thumbnail, the font, in a
        // FONT record, and the plate.
        val first = zero.u32(108).toInt()
        assertArrayEquals(cover, record(first))
        assertEquals("FONT", String(record(first + 2), 0, 4))
        assertArrayEquals(plate, record(first + 3))
        KindleFile.open(azw3).use { kindle ->
            val exth = checkNotNull(kindle.kf8).exth
            assertEquals(4L, exth.number(125))
            assertEquals("kindle:embed:0001", exth.text(129))
            assertEquals(0L, exth.number(201))
            assertEquals(1L, exth.number(202))
        }
    }

    @Test
    fun `fonts obfuscated as Adobe does are undone too, and SVG pictures are flows`() {
        val uuid = "urn:uuid:0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0"
        val svg =
            """<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink"
            viewBox="0 0 10 10"><image xlink:href="plate.jpg" width="10" height="10"/></svg>"""
        val epub =
            EpubSamples.write(
                file("Adobe.epub"),
                listOf(
                    Page(
                        "one.xhtml",
                        "<p>A drawing:</p><p><img src='images/drawing.svg'/></p>",
                        head = "<style>@font-face { src: url(fonts/k.otf); }</style>",
                    )
                ),
                pictures = mapOf("plate.jpg" to plate, "drawing.svg" to svg.toByteArray()),
                metadata = "<dc:identifier>$uuid</dc:identifier>",
                files =
                    mapOf(
                        "OEBPS/fonts/k.otf" to adobeObfuscated(otf, uuid),
                        ENCRYPTION to encryption(ADOBE, "OEBPS/fonts/k.otf"),
                    ),
            )

        val book = readBack(epub)

        val own = book.stylesOf(book.chapters.single()).single()
        val fontName = checkNotNull(Regex("""url\(([^)]*)\)""").find(own)).groupValues[1]
        assertArrayEquals(otf, book.resource(fontName).read())
        // The reader puts an SVG picture in the page, with its own picture a file of the book.
        val drawing = Jsoup.parse(book.chapters.single().body).selectFirst("svg image")
        assertNotNull(drawing)
        assertArrayEquals(plate, book.resource(checkNotNull(drawing).attr("xlink:href")).read())
    }

    private val otf = "OTTO".toByteArray() + ByteArray(1500).also { Random(9).nextBytes(it) }

    @Test
    fun `a WOFF font is the TrueType font it holds, and the sheet no longer says it's WOFF`() {
        val tables = mapOf("head" to ByteArray(54) { it.toByte() }, "name" to ByteArray(80) { 1 })
        val woff = woffOf(tables, packed = setOf("name"))
        val face = "@font-face { src: url(fonts/k.woff) format('woff'), url(k.woff2); }"
        val epub =
            EpubSamples.write(
                file("Woff.epub"),
                listOf(Page("one.xhtml", "<p>Words.</p>", head = "<style>$face</style>")),
                files = mapOf("OEBPS/fonts/k.woff" to woff),
            )

        val book = readBack(epub)

        val own = book.stylesOf(book.chapters.single()).single()
        val fontName = checkNotNull(Regex("""url\(([^)]*)\)""").find(own)).groupValues[1]
        assertArrayEquals(Woff.fontOf(woff), book.resource(fontName).read())
        assertFalse(own, own.contains("format"))
    }

    @Test(timeout = 30_000)
    fun `a sheet that starts many links it never ends converts at once`() {
        val sheet = "p { margin: 0 } " + "url(".repeat(400_000)
        val epub =
            EpubSamples.write(
                file("Links.epub"),
                listOf(Page("one.xhtml", "<p>Words.</p>", head = "<style>$sheet</style>")),
            )

        val book = readBack(epub)

        assertEquals("Words.", textOf(book.chapters.single()))
    }

    @Test
    fun `a fixed-layout book says so, with the size its pages were made at and its orientation`() {
        val viewport = """<meta name="viewport" content="width=1072, height=1448"/>"""
        val epub =
            EpubSamples.write(
                file("Fixed.epub"),
                listOf(Page("one.xhtml", "<p>A page.</p>", head = viewport)),
                metadata =
                    """<meta property="rendition:layout">pre-paginated</meta>""" +
                        """<meta property="rendition:orientation">portrait</meta>""",
            )

        KindleFile.open(azw3Of(epub)).use { kindle ->
            val exth = checkNotNull(kindle.kf8).exth
            assertEquals("true", exth.text(122))
            assertEquals("portrait", exth.text(124))
            assertEquals("1072x1448", exth.text(126))
        }
        assertTrue(readBack(epub).details.fixedLayout)
    }

    /** [font] obfuscated as the IDPF says, for a book whose unique identifier is [id]. */
    private fun idpfObfuscated(font: ByteArray, id: String): ByteArray {
        val key = MessageDigest.getInstance("SHA-1").digest(id.toByteArray())
        return mixed(font, key, 1040)
    }

    /** [font] obfuscated as Adobe does, for a book whose UUID is [uuid]. */
    private fun adobeObfuscated(font: ByteArray, uuid: String): ByteArray {
        val hex = uuid.removePrefix("urn:uuid:").replace("-", "")
        val key = ByteArray(16) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        return mixed(font, key, 1024)
    }

    private fun mixed(font: ByteArray, key: ByteArray, length: Int): ByteArray =
        font.copyOf().also { mixed ->
            for (i in 0 until minOf(length, mixed.size)) {
                mixed[i] = (mixed[i].toInt() xor key[i % key.size].toInt()).toByte()
            }
        }

    /** The `encryption.xml` of a book whose font at [path] is obfuscated by [algorithm]. */
    private fun encryption(algorithm: String, path: String): ByteArray =
        """<encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container"
            xmlns:enc="http://www.w3.org/2001/04/xmlenc#"><enc:EncryptedData>
            <enc:EncryptionMethod Algorithm="$algorithm"/>
            <enc:CipherData><enc:CipherReference URI="$path"/></enc:CipherData>
            </enc:EncryptedData></encryption>"""
            .toByteArray()

    private companion object {
        const val ENCRYPTION = "META-INF/encryption.xml"
        const val IDPF = "http://www.idpf.org/2008/embedding"
        const val ADOBE = "http://ns.adobe.com/pdf/enc#RC"
    }
}
