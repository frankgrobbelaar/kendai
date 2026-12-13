package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.books.BookOpener
import io.github.frankgrobbelaar.kendai.books.Opening
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.MAX_ENTRY_BYTES
import io.github.frankgrobbelaar.kendai.library.Samples
import io.github.frankgrobbelaar.kendai.library.bookXmlParser
import java.io.File
import java.io.RandomAccessFile
import java.io.StringReader
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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
import org.xmlpull.v1.XmlPullParser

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
        assertTrue(
            body,
            body.contains(
                """<span>bad</span> <a href="https://example.com/">web</a> <span>other</span>"""
            ),
        )
        assertTrue(body, body.contains("<p>Kept words</p>"))
    }

    @Test
    fun `an element whose name has a namespace prefix is taken apart, so it can't run or fetch`() {
        val web =
            DocumentConverter.readHtml(
                html(
                    """<html><body><p>Before</p>
<x:script xmlns:x="http://www.w3.org/1999/xhtml">alert(1)</x:script>
<s:script xmlns:s="http://www.w3.org/2000/svg">alert(2)</s:script>
<h:iframe xmlns:h="http://www.w3.org/1999/xhtml" srcdoc="&lt;script&gt;alert(3)&lt;/script&gt;"></h:iframe>
<h:img xmlns:h="http://www.w3.org/1999/xhtml" src="https://example.com/a.png"></h:img>
<h:a xmlns:h="http://www.w3.org/1999/xhtml" href="javascript:alert(4)">Tap</h:a>
<p>After</p></body></html>"""
                )
            )

        val body = web.chapters.single().body
        for (gone in
            listOf("script", "alert", "iframe", "img", "example.com", "javascript", "xmlns")) {
            assertFalse(body, body.contains(gone))
        }
        assertTrue(body, body.contains("Tap"))
        assertTrue(body, body.contains("<p>After</p>"))
    }

    @Test
    fun `prefixes nobody declared, as Word and Alpine write them, don't spoil the page`() {
        val web =
            DocumentConverter.readHtml(
                html(
                    """<html><body><h1>Office</h1>
<p class="MsoNormal">One<o:p></o:p></p>
<p><st1:place w:st="on">Cape Town</st1:place> <img v:shapes="_x0000_i1025" src="https://example.com/a.png" alt="Map"></p>
<p x-on:click="open = true" :class="{ shown: open }">Two</p>
<svg viewBox="0 0 10 10"><circle id="dot" r="1"/><use xlink:href="#dot"/></svg>
</body></html>"""
                )
            )

        val body = web.chapters.single().body
        assertTrue(body, body.contains("""<p class="MsoNormal">One</p>"""))
        assertTrue(body, body.contains("<p>Cape Town Map</p>"))
        assertTrue(body, body.contains("<p>Two</p>"))
        assertTrue(body, body.contains("""<use href="#dot""""))
    }

    @Test
    fun `a link out of the book keeps its words and what's in it, wherever it is`() {
        val web =
            DocumentConverter.readHtml(
                html(
                    """<html><head><title>Manual</title></head><body><a href="javascript:alert(1)">Top words</a>
<a href="part2.html"><h1>Part two</h1></a><p>Text</p></body></html>"""
                )
            )

        val body = web.chapters.single().body
        assertTrue(body, body.contains("<span>Top words</span>"))
        assertTrue(body, body.contains("""<div><h1 id="part-two">Part two</h1></div>"""))
        assertFalse(body, body.contains("href"))
        assertEquals(listOf("Part two"), web.contents.map { it.title })
    }

    @Test
    fun `a javascript link hidden by a control character, or set by an animation, goes`() {
        val web =
            DocumentConverter.readHtml(
                html(
                    """<html><body><p><a href="&#1;javascript:alert(1)">One</a> <a href="java&#9;script:alert(2)">Two</a></p>
<svg xmlns:xlink="http://www.w3.org/1999/xlink" viewBox="0 0 10 10"><a xlink:href="&#1;javascript:alert(3)"><text>Three</text></a>
<a><animate attributeName="href" values="javascript:alert(4)"/><text>Four</text></a></svg></body></html>"""
                )
            )

        val body = web.chapters.single().body
        assertFalse(body, body.contains("javascript"))
        assertFalse(body, body.contains("animate"))
        assertTrue(body, body.contains("<p><span>One</span> <span>Two</span></p>"))
        assertTrue(body, body.contains("<g><text>Three</text></g>"))
    }

    @Test
    fun `inline SVG and MathML are drawn, each in its own namespace`() {
        val web =
            DocumentConverter.readHtml(
                html(
                    """<html><body><p>A dot <svg viewBox="0 0 10 10"><circle cx="5" cy="5" r="4"/></svg>
and an equation <math display="block"><mi>x</mi><mo>=</mo><mn>2</mn></math></p></body></html>"""
                )
            )

        val body = web.chapters.single().body
        assertTrue(
            body,
            body.contains("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 10 10">"""),
        )
        assertTrue(
            body,
            body.contains("""<math xmlns="http://www.w3.org/1998/Math/MathML" display="block">"""),
        )
        val namespaces = namespacesIn(body)
        assertEquals("http://www.w3.org/2000/svg", namespaces["circle"])
        assertEquals("http://www.w3.org/1998/Math/MathML", namespaces["mi"])
        val opf = entryOf(web, "OEBPS/content.opf")
        assertTrue(opf, opf.contains("""properties="mathml svg""""))
    }

    @Test
    fun `comments go, and what shows nothing before a heading doesn't make a chapter of its own`() {
        val web =
            DocumentConverter.readHtml(
                html(
                    """<html><body><!-- made -- by hand --><a name="top"></a><br>
<h1>One</h1><p>Words <!-- a -- note --> here</p><h1>Two</h1><p>More</p></body></html>"""
                )
            )

        assertEquals(listOf("One", "Two"), web.chapters.map { it.title })
        val first = web.chapters.first().body
        assertFalse(first, first.contains("<!--"))
        assertTrue(first, first.contains("<p>Words  here</p>"))
        assertTrue(first, first.startsWith("""<span id="top"></span><br />"""))
    }

    @Test
    fun `an XHTML page's empty elements don't swallow the page, and its language is kept`() {
        val file =
            Samples.text(
                File(folder.root, "Notes.xhtml"),
                """<?xml version="1.0" encoding="utf-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xml:lang="fr"><head><title/><script src="x.js"/></head>
<body><a id="top"/><h1>Un</h1><p>Texte</p><h1>Deux</h1><p>Plus</p></body></html>""",
            )

        val web = DocumentConverter.readHtml(file)

        assertEquals("fr", web.details.language)
        assertEquals(listOf("Un", "Deux"), web.chapters.map { it.title })
        val first = web.chapters.first().body
        assertTrue(
            first,
            first.startsWith("""<span id="top"></span><h1 id="un">Un</h1><p>Texte</p>"""),
        )
    }

    @Test
    fun `attributes written in capitals come out in lower case, and old anchors' names as ids`() {
        val web =
            DocumentConverter.readHtml(
                html(
                    """<HTML><BODY><H1>One</H1><P CLASS="lead" STYLE="color: teal">See <A HREF="#end">the end</A>.</P>
<TABLE><TR><TD COLSPAN="2" ALIGN="left" BGCOLOR="red">Cell</TD></TR></TABLE><P HIDDEN>Draft</P>
<H1>Two</H1><P><A NAME="end">The end</A></P></BODY></HTML>"""
                )
            )

        val first = web.chapters[0].body
        assertTrue(
            first,
            first.contains(
                """<p class="lead" style="color: teal">See <a href="chapter-002.xhtml#end">the end</a>.</p>"""
            ),
        )
        assertTrue(first, first.contains("""<td colspan="2" align="left">Cell</td>"""))
        assertTrue(first, first.contains("""<p hidden="">Draft</p>"""))
        val second = web.chapters[1].body
        assertTrue(second, second.contains("""<p><span id="end">The end</span></p>"""))
    }

    @Test
    fun `a page's styles for print, another language or a template aren't used, others keep media`() {
        val web =
            DocumentConverter.readHtml(
                html(
                    """<html><head><style media="print">body { display: none; }</style>
<style type="text/x-less">@c: red; p { color: @c; }</style>
<style media="screen and (min-width: 40em)">p { margin: 2em; }</style>
<style>p { color: teal; }</style></head><body><p>Words</p>
<template><style>p { visibility: hidden; }</style></template></body></html>"""
                )
            )

        assertFalse(web.styles, web.styles.contains("display: none"))
        assertFalse(web.styles, web.styles.contains("@c"))
        assertFalse(web.styles, web.styles.contains("visibility"))
        assertTrue(
            web.styles,
            web.styles.contains("@media screen and (min-width: 40em) {\np { margin: 2em; }"),
        )
        assertTrue(web.styles, web.styles.contains("p { color: teal; }"))
    }

    @Test
    fun `a page's style sheets are each a file of their own, linked in order after kendai's`() {
        val web =
            DocumentConverter.readHtml(
                html(
                    "<html><head><style>p { color: teal; }</style>" +
                        "<style>h1 { color: navy; }</style></head><body><p>x</p></body></html>"
                )
            )

        assertEquals(listOf("p { color: teal; }", "h1 { color: navy; }"), web.sheets)
        assertEquals("p { color: teal; }", entryOf(web, "OEBPS/style-1.css"))
        assertEquals("h1 { color: navy; }", entryOf(web, "OEBPS/style-2.css"))
        val head = web.chapters.single().head
        assertTrue(head, head.indexOf("style.css") < head.indexOf("style-1.css"))
        assertTrue(head, head.indexOf("style-1.css") < head.indexOf("style-2.css"))
        val manifest = entryOf(web, "OEBPS/content.opf")
        assertTrue(manifest, manifest.contains("href=\"style-2.css\""))
    }

    @Test
    fun `links are in the seal's colour, unless the page colours its own`() {
        val notes =
            DocumentConverter.readMarkdown(markdown("Read [the guide](https://example.com)."))
        val page =
            DocumentConverter.readHtml(
                html(
                    """<html><head><style>a { color: green; }</style></head>""" +
                        """<body><a href="https://example.com">The guide</a></body></html>"""
                )
            )

        // The seal a touch darker, which reads on Sepia's page as well as Paper's.
        val seal = "a { color: #a43d29; }"
        assertTrue(notes.styles, notes.styles.contains(seal))
        // The page's own colour comes after kendai's, so it's the one that counts.
        val own = page.styles.indexOf("a { color: green; }")
        assertTrue(page.styles, page.styles.indexOf(seal) in 0 until own)
    }

    @Test
    fun `a sheet's @charset goes, as in a file of its own it would say how to read the file`() {
        val web =
            DocumentConverter.readHtml(
                html(
                    """<html><head><style>@charset "windows-1252";""" +
                        "\np { color: red; }</style>" +
                        """<style>  @CHARSET 'iso-8859-1'; h1 { color: blue; }</style>""" +
                        """<style>@import "a.css";@charset "utf-8";@charset "windows-1252";""" +
                        """em { color: green; }</style></head><body><h1>Café</h1></body></html>"""
                )
            )

        assertEquals(
            listOf("p { color: red; }", "h1 { color: blue; }", "em { color: green; }"),
            web.sheets.map { it.trim() },
        )
    }

    @Test
    fun `nothing in a page's styles, drawings or links fetches anything`() {
        val web =
            DocumentConverter.readHtml(
                html(
                    """<html><head><style>@import url("https://example.com/a.css");
@IMPORT 'https://example.com/b.css';
p { background: url(https://example.com/c.png); }
circle { fill: url(#paint); }</style>
<style>q { background: \75 rl(https://example.com/d.png); }</style></head>
<body><p style="background: url('https://example.com/e.png')">One</p>
<p style="background: \75 rl(https://example.com/f.png)">Two</p>
<p style="color: teal">Three</p>
<svg viewBox="0 0 10 10"><image href="https://example.com/g.png"/><image href="data:image/png;base64,AAAA"/><circle r="1" fill="url(https://example.com/h.svg#p)"/></svg>
<a ping="https://example.com/ping" href="https://example.com/">Four</a></body></html>"""
                )
            )

        assertFalse(web.styles, web.styles.contains("example.com"))
        assertFalse(web.styles, web.styles.contains("@import", ignoreCase = true))
        assertFalse(web.styles, web.styles.contains("q {"))
        assertTrue(web.styles, web.styles.contains("p { background: none; }"))
        assertTrue(web.styles, web.styles.contains("circle { fill: url(#paint); }"))
        val body = web.chapters.single().body
        val link = """<a href="https://example.com/">Four</a>"""
        assertTrue(body, body.contains(link))
        assertFalse(body, body.replace(link, "").contains("example.com"))
        assertTrue(body, body.contains("<p>One</p>\n<p>Two</p>"))
        assertTrue(body, body.contains("""<p style="color: teal">Three</p>"""))
        assertTrue(body, body.contains("""<image href="data:image/png;base64,AAAA""""))
    }

    @Test
    fun `an HTML page that doesn't say its encoding is read as its bytes are`() {
        val file = File(folder.root, "Old.htm")
        file.writeBytes(
            "<html><body><p>Café crème</p></body></html>".toByteArray(charset("windows-1252"))
        )

        val web = DocumentConverter.readHtml(file)

        assertEquals("<p>Café crème</p>", web.chapters.single().body)
    }

    @Test
    fun `an HTML page is read in the encoding it says, as a browser takes it`() {
        val file = File(folder.root, "Latin.html")
        file.writeBytes(
            ("""<html><head><meta http-equiv="Content-Type" content="text/html; charset=iso-8859-1">""" +
                    "</head><body><p>It’s café</p></body></html>")
                .toByteArray(charset("windows-1252"))
        )

        val web = DocumentConverter.readHtml(file)

        assertEquals("<p>It’s café</p>", web.chapters.single().body)
    }

    @Test
    fun `one stray byte in a UTF-8 document doesn't garble its accents`() {
        val file = File(folder.root, "Stray.md")
        file.writeBytes(
            "# Café\n\nCrème brûlée, déjà vu".toByteArray() +
                byteArrayOf(0x92.toByte()) +
                "s.".toByteArray()
        )

        val web = DocumentConverter.readMarkdown(file)

        assertEquals("Café", web.details.title)
        val body = web.chapters.single().body
        assertTrue(body, body.contains("Crème brûlée, déjà vu\uFFFDs."))
    }

    @Test
    fun `links find their places, through a link's own id, the document's name and escapes`() {
        val readme =
            markdown(
                """# Read me

See [the install](README.md#install), [the café](#caf%C3%A9) and [the end](./README.md#end).

## Install

Run it.<a id="n1" href="notes.html">1</a>

## Café

Back to [the note](#n1).

## End

Done.
""",
                "README.md",
            )

        val web = DocumentConverter.readMarkdown(readme)

        val first = web.chapters[0].body
        assertTrue(first, first.contains("""<a href="chapter-002.xhtml#install">the install</a>"""))
        assertTrue(first, first.contains("""<a href="chapter-003.xhtml#caf%C3%A9">the café</a>"""))
        assertTrue(first, first.contains("""<a href="chapter-004.xhtml#end">the end</a>"""))
        assertTrue(
            web.chapters[1].body,
            web.chapters[1].body.contains("""<span id="n1">1</span>"""),
        )
        val cafe = web.chapters[2].body
        assertTrue(cafe, cafe.contains("""<a href="chapter-002.xhtml#n1">the note</a>"""))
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
    fun `a picture that can't be found, or is too big, leaves its words, and the rest reads`() {
        val guide = folder.newFolder("guide")
        RandomAccessFile(File(guide, "huge.png"), "rw").use {
            it.write(Samples.PNG)
            it.setLength(MAX_ENTRY_BYTES + 1L)
        }
        val file =
            Samples.text(File(guide, "Guide.md"), "![Odd](a%00b.png) ![Huge](huge.png) Words.")

        val web = DocumentConverter.readMarkdown(file)

        assertTrue(web.resources.isEmpty())
        assertEquals("<p>Odd Huge Words.</p>", web.chapters.single().body.trim())
    }

    @Test
    fun `what a page shows without scripts or plugins stays`() {
        File(folder.root, "lazy.png").writeBytes(Samples.PNG)
        val web =
            DocumentConverter.readHtml(
                html(
                    """<html><body><img data-src="lazy.png" alt=""><noscript><img src="lazy.png" alt="Lazy"></noscript>
<object data="movie.swf"><p>The movie, in words.</p></object></body></html>"""
                )
            )

        val body = web.chapters.single().body
        assertTrue(body, body.contains("""<img src="images/picture-1.png" alt="Lazy" />"""))
        assertTrue(body, body.contains("<p>The movie, in words.</p>"))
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
        assertTrue(web.styles, web.styles.contains("p { color: teal; }"))
        assertEquals(listOf("Erste", "Zweite"), web.chapters.map { it.title })
        assertEquals("""<h1 id="erste">Erste</h1><p>Eins &amp; zwei</p>""", web.chapters[0].body)
        val second = web.chapters[1].body
        assertTrue(second, second.contains("<p>Drei<br />vier</p>"))
        assertTrue(
            second,
            second.contains("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 10 10">"""),
        )
    }

    @Test
    fun `a page's headings in its layout split it, and its navigation stays with the first`() {
        val web =
            DocumentConverter.readHtml(
                html(
                    """<html><body><nav><a href="#a">One</a></nav><div class="page"><h2 id="a">One</h2><p>x</p>
<h2>Two</h2><p>y</p></div><aside><h2>Elsewhere</h2></aside></body></html>"""
                )
            )

        assertEquals(listOf("One", "Two"), web.chapters.map { it.title })
        assertTrue(web.chapters[0].body, web.chapters[0].body.startsWith("<nav>"))
        assertEquals(
            listOf("chapter-001.xhtml#a", "chapter-002.xhtml", "chapter-002.xhtml#elsewhere"),
            web.contents.map { it.href },
        )
    }

    @Test
    fun `a document wrapped in one element, as Word's is, splits at its headings`() {
        val word =
            DocumentConverter.readHtml(
                html(
                    """<html><body lang=EN-ZA>
<div class="WordSection1"><h1>One</h1><p>x</p><h1>Two</h1><p>y</p></div>
</body></html>"""
                )
            )
        val typora =
            DocumentConverter.readHtml(
                html(
                    """<html><body class="typora-export"><div class="typora-export-content">
<div id="write"><h2>Three</h2><p>z</p><h2>Four</h2><p>w</p></div></div></body></html>"""
                )
            )

        assertEquals(listOf("One", "Two"), word.chapters.map { it.title })
        assertEquals(
            """<div class="WordSection1"><h1 id="one">One</h1><p>x</p></div>""",
            word.chapters.first().body.trim(),
        )
        // Word says a page's language on its body.
        assertEquals("EN-ZA", word.details.language)
        assertEquals(listOf("Three", "Four"), typora.chapters.map { it.title })
        // Typora's themes style what's in its #write.
        assertEquals(
            """<div class="typora-export-content"><div id="write"><h2 id="four">Four</h2><p>w</p></div></div>""",
            typora.chapters[1].body,
        )
    }

    @Test
    fun `headings with the same words get ids in turn, past the ids the page has`() {
        val tips = (1..4).flatMap { listOf("## Tips", "Tip $it.") }
        val text = listOf("# Guide", """<p id="tips-1">Taken.</p>""") + tips
        val web = DocumentConverter.readMarkdown(markdown(text.joinToString("\n\n")))

        assertEquals(
            listOf(
                "chapter-002.xhtml",
                "chapter-003.xhtml",
                "chapter-004.xhtml",
                "chapter-005.xhtml",
            ),
            web.contents.single().children.map { it.href },
        )
        val ids = web.chapters.drop(1).map { Regex("""<h2 id="([^"]+)"""").find(it.body)?.value }
        assertEquals(
            listOf("tips", "tips-2", "tips-3", "tips-4").map { """<h2 id="$it"""" },
            ids,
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
    fun `converting a document says how far it's got, and stops when it's cancelled`() =
        runBlocking {
            val source = markdown(guide)
            val to = File(folder.root, "Starfall.epub")
            val told = mutableListOf<Float>()

            val converting = launch {
                BookConverter().convert(source, BookFormat.Epub, to) { done ->
                    told += done
                    cancel()
                }
            }
            converting.join()

            assertTrue(converting.isCancelled)
            assertTrue(told.toString(), told.single() < 0.9f)
            assertFalse(to.exists())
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

    /** Each element's namespace, as an EPUB reader's XML parser reads [body] in its page. */
    private fun namespacesIn(body: String): Map<String, String> {
        val page = """<html xmlns="http://www.w3.org/1999/xhtml"><body>$body</body></html>"""
        val parser = bookXmlParser().apply { setInput(StringReader(page)) }
        val namespaces = mutableMapOf<String, String>()
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG) {
                namespaces[parser.name] = parser.namespace
            }
        }
        return namespaces
    }
}
