package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.books.BookOpener
import io.github.frankgrobbelaar.kendai.books.Opening
import io.github.frankgrobbelaar.kendai.library.Samples
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class DocumentConverterTest {
    @get:Rule val folder = TemporaryFolder()

    private fun markdown(text: String, name: String = "Starfall.md"): File =
        Samples.text(File(folder.newFolder(), name), text)

    private fun html(text: String): File = Samples.text(File(folder.root, "Manual.html"), text)

    private val guide =
        """# Starfall Tactics

A guide to the whole game.

## Basics

Move with the arrows. See [the bosses](#bosses).

### Controls

| Key | Does |
| --- | --- |
| A | Jumps |

## Bosses

The Archivist waits in the archive.
"""

    @Test
    fun `a Markdown document becomes chapters at its sections, with its contents`() {
        val web = DocumentConverter.readMarkdown(markdown(guide))

        assertEquals("Starfall Tactics", web.details.title)
        assertEquals(listOf("Starfall Tactics", "Basics", "Bosses"), web.chapters.map { it.title })
        val top = web.contents.single()
        assertEquals("Starfall Tactics" to "chapter-001.xhtml", top.title to top.href)
        assertEquals(
            listOf("chapter-002.xhtml", "chapter-003.xhtml"),
            top.children.map { it.href },
        )
        assertEquals(
            "chapter-002.xhtml#controls",
            top.children.first().children.single().href,
        )
        val basics = web.chapters[1].body
        assertTrue(basics, basics.contains("""<a href="chapter-003.xhtml#bosses">the bosses</a>"""))
        assertTrue(basics, basics.contains("<td>Jumps</td>"))
    }

    @Test
    fun `a document without a heading is one chapter, called after its file`() {
        val web = DocumentConverter.readMarkdown(markdown("Just a note.", "Speedrun_notes.md"))

        assertEquals("Speedrun notes", web.details.title)
        assertEquals(listOf("Speedrun notes"), web.chapters.map { it.title })
        assertEquals("<p>Just a note.</p>", web.chapters.single().body.trim())
        assertEquals(listOf("chapter-001.xhtml"), web.contents.map { it.href })
    }

    @Test
    fun `nothing in a document runs, and links out of the book are left as words`() {
        val web =
            DocumentConverter.readMarkdown(
                markdown(
                    """Hello <script>alert(1)</script><b onclick="steal()">there</b>.

<a href="javascript:alert(2)">bad</a> <a href="https://example.com/">web</a> <a href="other.md">other</a>

<iframe src="https://example.com/"></iframe><form action="https://example.com/"><p>Kept words</p><input name="q"/></form>
"""
                )
            )

        val body = web.chapters.single().body
        assertFalse(body, body.contains("script"))
        assertFalse(body, body.contains("onclick"))
        assertFalse(body, body.contains("iframe"))
        assertFalse(body, body.contains("input"))
        assertTrue(body, body.contains("<b>there</b>"))
        assertTrue(body, body.contains("""bad <a href="https://example.com/">web</a> other"""))
        assertTrue(body, body.contains("<p>Kept words</p>"))
    }

    @Test
    fun `pictures from the document's folder come with it, and others leave their words`() {
        val guide = folder.newFolder("guide")
        File(guide, "images").mkdirs()
        File(guide, "images/the map.png").writeBytes(Samples.PNG)
        File(guide, "notes.txt").writeText("Not a picture")
        File(folder.newFolder("outside"), "secret.png").writeBytes(Samples.PNG)
        val file =
            Samples.text(
                File(guide, "Starfall.md"),
                "![The map](images/the%20map.png) ![Again](<images/the map.png>) " +
                    "![Web](https://example.com/a.png) ![Notes](notes.txt) " +
                    "![Secret](../outside/secret.png)",
            )

        val web = DocumentConverter.readMarkdown(file)

        assertEquals(listOf("images/picture-1.png"), web.resources.map { it.name })
        assertEquals(Samples.PNG.toList(), web.resources.single().read().toList())
        val body = web.chapters.single().body
        assertTrue(body, body.contains("""<img src="images/picture-1.png" alt="The map" />"""))
        assertTrue(body, body.contains("""<img src="images/picture-1.png" alt="Again" />"""))
        assertTrue(body, body.contains("Web Notes Secret"))
    }

    @Test
    fun `an HTML page keeps its title, language and styles, and splits at its headings`() {
        val web =
            DocumentConverter.readHtml(
                html(
                    """<!DOCTYPE html><html lang="de"><head><title>Handbuch</title>
<style>p { color: teal; }</style><script>alert(1)</script></head>
<body><h1>Erste</h1><p>Eins &amp; zwei</p><h1>Zweite</h1><p onclick="x()">Drei<br>vier</p>
<svg viewBox="0 0 10 10"><rect width="10" height="10"/></svg></body></html>"""
                )
            )

        assertEquals("Handbuch", web.details.title)
        assertEquals("de", web.details.language)
        assertTrue(web.style, web.style.contains("p { color: teal; }"))
        assertEquals(listOf("Erste", "Zweite"), web.chapters.map { it.title })
        assertEquals("""<h1 id="erste">Erste</h1><p>Eins &amp; zwei</p>""", web.chapters[0].body)
        val second = web.chapters[1].body
        assertTrue(second, second.contains("<p>Drei<br />vier</p>"))
        assertTrue(second, second.contains("""<svg viewBox="0 0 10 10">"""))
    }

    @Test
    fun `a page whose headings are inside its layout is one chapter`() {
        val web =
            DocumentConverter.readHtml(
                html(
                    """<html><body><div class="page"><h2 id="a">One</h2><p>x</p>
<h2>Two</h2><p>y</p></div></body></html>"""
                )
            )

        assertEquals(1, web.chapters.size)
        assertEquals(
            listOf("chapter-001.xhtml#a", "chapter-001.xhtml#two"),
            web.contents.map { it.href },
        )
    }

    @Test
    fun `text in an older encoding still reads`() {
        val file = File(folder.root, "Caf.md")
        file.writeBytes("# Café guide\n\nCrème.".toByteArray(charset("windows-1252")))

        val web = DocumentConverter.readMarkdown(file)

        assertEquals("Café guide", web.details.title)
        assertTrue(web.chapters.single().body.contains("Crème."))
    }

    @Test
    fun `a document opens in the reader as a book`() = runTest {
        val opening = BookOpener(RuntimeEnvironment.getApplication()).open(markdown(guide).path)

        val publication = (opening as Opening.Ready).book
        assertEquals("Starfall Tactics", publication.metadata.title)
        assertEquals(3, publication.readingOrder.size)
        assertEquals("Basics", publication.tableOfContents.single().children.first().title)
        publication.close()
    }
}
