package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.books.BookOpener
import io.github.frankgrobbelaar.kendai.books.Opening
import io.github.frankgrobbelaar.kendai.library.Samples
import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class Fb2ConverterTest {
    @get:Rule val folder = TemporaryFolder()

    private fun fb2(text: String): File =
        File(folder.root, "Valley.fb2").apply { writeText(text, Charsets.UTF_8) }

    private val book =
        """<?xml version="1.0" encoding="utf-8"?>
<FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink">
<description><title-info>
<author><first-name>Arthur</first-name><middle-name>Conan</middle-name><last-name>Doyle</last-name></author>
<book-title>The Valley of Fear</book-title>
<annotation><p>Holmes and a cipher.</p></annotation>
<coverpage><image l:href="#cover.png"/></coverpage>
<lang>en</lang>
<sequence name="Sherlock Holmes" number="7"/>
</title-info>
<document-info><id>valley-1</id></document-info>
<publish-info><publisher>Smith, Elder</publisher><year>1915</year></publish-info>
</description>
<body>
<title><p>The Valley of Fear</p></title>
<epigraph><p>A tale.</p><text-author>Watson</text-author></epigraph>
<section id="part1"><title><p>Part I</p><p>The Tragedy of Birlstone</p></title>
<section><title><p>The Warning</p></title>
<p>“I am inclined to think—” said I.<a l:href="#n1" type="note">1</a></p>
<p>Holmes&nbsp;smiled, <emphasis>very</emphasis> <strong>slowly</strong> &amp; quietly.</p>
<image l:href="#map.png"/>
</section>
<section><title><p>Sherlock Holmes Discourses</p></title><p>See <a l:href="#part1">the start</a>.</p></section>
</section>
<section><title><p>Part II</p></title><poem><stanza><v>A line of verse</v></stanza></poem></section>
</body>
<body name="notes"><title><p>Notes</p></title>
<section id="n1"><title><p>1</p></title><p>A note about the warning.</p></section>
</body>
<binary id="cover.png" content-type="image/png">${Base64.getEncoder().encodeToString(Samples.PNG)}</binary>
<binary id="map.png" content-type="image/png">${Base64.getEncoder().encodeToString(Samples.PNG)}</binary>
</FictionBook>
"""

    @Test
    fun `an FB2 book becomes chapters with its details, contents, notes and pictures`() {
        val web = Fb2Converter.read(fb2(book))

        assertEquals("The Valley of Fear", web.details.title)
        assertEquals(listOf("Arthur Conan Doyle"), web.details.authors)
        assertEquals("Sherlock Holmes", web.details.series)
        assertEquals(7.0, web.details.seriesIndex)
        assertEquals("valley-1", web.details.identifier)
        assertEquals("en", web.details.language)
        assertEquals("Holmes and a cipher.", web.details.description)
        assertEquals("1915", web.details.date)
        assertEquals(
            listOf("The Valley of Fear", "Part I The Tragedy of Birlstone", "Part II", "Notes"),
            web.chapters.map { it.title },
        )
        assertEquals(
            listOf("The Warning", "Sherlock Holmes Discourses"),
            web.contents[1].children.map { it.title },
        )
        assertEquals(2, web.resources.size)
        assertNotNull(web.cover)
        val partOne = web.chapters[1].body
        // The note's link leads to the notes' chapter, and a link back to its own.
        assertTrue(
            partOne,
            partOne.contains("""<a href="chapter-004.xhtml#n1" class="note">1</a>"""),
        )
        assertTrue(partOne, partOne.contains("""<a href="chapter-002.xhtml#part1">the start</a>"""))
        assertTrue(
            partOne,
            partOne.contains("Holmes smiled, <em>very</em> <strong>slowly</strong> &amp; quietly."),
        )
        assertTrue(
            partOne,
            partOne.contains(
                """<div class="section" id="part1"><h1 class="title">Part I<br/>The Tragedy of Birlstone</h1>"""
            ),
        )
        assertTrue(partOne, partOne.contains("""<h2 class="title">The Warning</h2>"""))
        assertTrue(
            partOne,
            partOne.contains("""<div class="image"><img src="images/2-map.png" alt=""/></div>"""),
        )
    }

    @Test
    fun `the book packs as an EPUB that Readium opens`() = runTest {
        val epub = File(folder.root, "Valley.epub")
        EpubPacker.pack(Fb2Converter.read(fb2(book)), epub)

        ZipFile(epub).use { zip ->
            val first = zip.entries().nextElement()
            assertEquals("mimetype", first.name)
            assertEquals(ZipEntry.STORED, first.method)
        }
        val opening = BookOpener(RuntimeEnvironment.getApplication()).open(epub.path)
        val publication = (opening as Opening.Ready).book
        assertEquals("The Valley of Fear", publication.metadata.title)
        assertEquals(5, publication.readingOrder.size)
        assertEquals("Part I The Tragedy of Birlstone", publication.tableOfContents[1].title)
        publication.close()
    }

    @Test
    fun `a book without sections is one chapter`() {
        val plain =
            """<?xml version="1.0" encoding="utf-8"?>
<FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0">
<description><title-info><book-title>Short</book-title></title-info></description>
<body><p>Only this.</p></body>
</FictionBook>"""

        val web = Fb2Converter.read(fb2(plain))

        assertEquals(1, web.chapters.size)
        assertEquals("und", web.details.language)
        assertTrue(web.details.identifier.startsWith("urn:uuid:"))
        assertEquals("<p>Only this.</p>", web.chapters.single().body)
    }

    @Test
    fun `a file that isn't FB2 says so`() {
        val text = File(folder.root, "Not.fb2").apply { writeText("not xml at all") }

        assertThrows(IOException::class.java) { Fb2Converter.read(text) }
    }

    /** A book called "Odd" with this [body], and these [binaries]. */
    private fun odd(body: String, binaries: String = ""): File =
        fb2(
            """<?xml version="1.0" encoding="utf-8"?>
<FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink">
<description><title-info><book-title>Odd</book-title></title-info></description>
<body>$body</body>$binaries
</FictionBook>"""
        )

    @Test
    fun `HTML's character names and prefixes nobody declared still read`() {
        val web =
            Fb2Converter.read(
                odd(
                    """<section id="s"><p>One &bull; two &madeup; <a xlink:href="#s">back</a></p></section>"""
                )
            )

        val body = web.chapters.single().body
        assertTrue(body, body.contains("One • two &amp;madeup; "))
        assertTrue(body, body.contains("""<a href="chapter-001.xhtml#s">back</a>"""))
    }

    @Test
    fun `pictures are known by their bytes, and one that isn't a picture is left out`() {
        val png = Base64.getEncoder().encodeToString(Samples.PNG)
        val text = Base64.getEncoder().encodeToString("not a picture".toByteArray())
        val web =
            Fb2Converter.read(
                odd(
                    """<section><p>A map.</p>
<image l:href="#map.jpg"/><image l:href="#bad"/><image l:href="#text"/></section>""",
                    binaries =
                        """<binary id="map.jpg" content-type="image/jpg">$png</binary>
<binary id="bad" content-type="image/png">A</binary>
<binary id="text" content-type="image/png">$text</binary>""",
                )
            )

        val picture = web.resources.single()
        assertEquals("image/png", picture.mediaType)
        assertEquals("images/1-map.png", picture.name)
        val body = web.chapters.single().body
        assertEquals(1, Regex("<img ").findAll(body).count())
    }

    @Test
    fun `loose words, bare titles and what lies between sections are kept`() {
        val web =
            Fb2Converter.read(
                odd(
                    """<section><title>A bare title</title>Loose words<p>A paragraph.</p>
<section><title><p>One</p></title><p>First.</p></section>
<p>Between.</p>
<section><title><p>Two</p></title><p>Second.</p></section>
</section>"""
                )
            )

        val chapter = web.chapters.single()
        assertEquals("A bare title", chapter.title)
        assertTrue(chapter.body, chapter.body.contains("""<h1 class="title">A bare title</h1>"""))
        assertTrue(chapter.body, chapter.body.contains("<p>Loose words</p><p>A paragraph.</p>"))
        assertTrue(chapter.body, chapter.body.contains("<p>Between.</p>"))
        assertEquals(listOf("A bare title"), web.contents.map { it.title })
        assertEquals(listOf("One", "Two"), web.contents.single().children.map { it.title })
    }

    @Test
    fun `an untitled section gives way to the titled ones in it, or to its number`() {
        val web =
            Fb2Converter.read(
                odd(
                    """<section><p>No title.</p></section>
<section><section><title><p>Inner</p></title><p>In.</p></section></section>"""
                )
            )

        assertEquals(listOf("Odd", "Odd"), web.chapters.map { it.title })
        assertEquals(listOf("1", "Inner"), web.contents.map { it.title })
        assertEquals(
            listOf("chapter-001.xhtml", "chapter-002.xhtml#kendai-section-1"),
            web.contents.map { it.href },
        )
    }

    @Test
    fun `a long section that holds sections is split into chapters`() {
        val page = "<p>${"word ".repeat(8_000)}</p>"
        val web =
            Fb2Converter.read(
                odd(
                    """<section id="long"><title><p>Long</p></title><p>Before the first.</p>
<section><title><p>Sub 1</p></title>$page</section>
<section><title><p>Sub 2</p></title>$page</section>
<section><title><p>Sub 3</p></title>$page<p><a l:href="#long">To the start</a></p></section>
</section>"""
                )
            )

        assertEquals(listOf("Long", "Sub 1", "Sub 2", "Sub 3"), web.chapters.map { it.title })
        val start = web.chapters[0].body
        assertTrue(
            start,
            start.startsWith("""<div class="section" id="long"><h1 class="title">Long</h1>"""),
        )
        assertTrue(start, !start.contains("Sub 1"))
        assertTrue(
            web.chapters[1].body.startsWith("""<div class="section" id="kendai-section-1"><h2""")
        )
        assertTrue(
            web.chapters[3].body.contains("""<a href="chapter-001.xhtml#long">To the start</a>""")
        )
        val long = web.contents.single()
        assertEquals("chapter-001.xhtml#long", long.href)
        assertEquals(
            listOf(
                "chapter-002.xhtml#kendai-section-1",
                "chapter-003.xhtml#kendai-section-2",
                "chapter-004.xhtml#kendai-section-3",
            ),
            long.children.map { it.href },
        )
    }

    @Test
    fun `ids that aren't plain letters stay apart, and links to them work`() {
        val web =
            Fb2Converter.read(
                odd(
                    """<section id="глава-1"><title><p>Глава</p></title>
<p><a l:href="#глава-1">here</a></p></section>"""
                )
            )

        val body = web.chapters.single().body
        val id = "_433__43b__430__432__430_-1"
        assertTrue(body, body.contains("""<div class="section" id="$id">"""))
        assertTrue(body, body.contains("""<a href="chapter-001.xhtml#$id">here</a>"""))
    }

    @Test
    fun `a link that leads nowhere safe is left as its text`() {
        val web =
            Fb2Converter.read(
                odd(
                    """<section>
<p><a l:href="javascript:alert(1)">bad</a> <a l:href="https://example.com/">web</a> <a l:href="file:///etc/hosts">file</a></p>
</section>"""
                )
            )

        val body = web.chapters.single().body
        assertTrue(
            body,
            body.contains("""<p>bad <a href="https://example.com/">web</a> file</p>"""),
        )
    }

    @Test
    fun `a book nested thousands of levels deep is refused`() {
        val deep = "<section>".repeat(1_000) + "<p>Down here.</p>" + "</section>".repeat(1_000)

        assertThrows(IOException::class.java) { Fb2Converter.read(odd(deep)) }
    }
}
