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

/** Documents as the tools people write them with make them, and the books they become. */
@RunWith(RobolectricTestRunner::class)
class DocumentShapesTest {
    @get:Rule val folder = TemporaryFolder()

    private fun html(text: String): File = Samples.text(File(folder.root, "Page.html"), text)

    private fun markdown(text: String, name: String = "Notes.md"): File =
        Samples.text(File(folder.newFolder(), name), text)

    /** Each chapter's first id, as its first heading has it. */
    private fun idsOf(web: WebBook): List<String?> =
        web.chapters.map { Regex("""<h\d id="([^"]+)"""").find(it.body)?.groupValues?.get(1) }

    @Test
    fun `ids are made good and unique, and links still find them`() {
        val web =
            DocumentConverter.readHtml(
                html(
                    """<html><body><p id="n">1</p><p id="n">2</p><a name="n"></a><h2 id="my part">Part</h2><p id="">x</p><p id="100%">y</p>
<p><a href="#n">One</a> <a href="#my%20part">Two</a> <a href="#my part">Three</a> <a href="#100%">Four</a></p></body></html>"""
                )
            )

        val body = web.chapters.single().body
        assertTrue(
            body,
            body.contains(
                """<p id="n">1</p><p id="n-1">2</p><span id="n-2"></span>""" +
                    """<h2 id="my-part">Part</h2><p>x</p><p id="100%">y</p>"""
            ),
        )
        assertTrue(
            body,
            body.contains(
                """<a href="chapter-001.xhtml#n">One</a> <a href="chapter-001.xhtml#my-part">Two</a> """ +
                    """<a href="chapter-001.xhtml#my-part">Three</a> <a href="chapter-001.xhtml#100%25">Four</a>"""
            ),
        )
        assertEquals(listOf("chapter-001.xhtml#my-part"), web.contents.map { it.href })
    }

    @Test
    fun `an id in a drawing that had to change is changed in what the drawing points at`() {
        val icon =
            """<svg viewBox="0 0 2 2"><defs><linearGradient id="paint"><stop offset="0"/></linearGradient></defs>""" +
                """<circle r="1" fill="url(#paint)"/><use href="#paint"/></svg>"""

        val web =
            DocumentConverter.readHtml(
                html("<html><body><h1>One</h1><p>$icon</p><h1>Two</h1><p>$icon</p></body></html>")
            )

        val second = web.chapters[1].body
        assertTrue(second, second.contains("""<linearGradient id="paint-1">"""))
        assertTrue(second, second.contains("""fill="url(#paint-1)""""))
        assertTrue(second, second.contains("""<use href="#paint-1">"""))
        assertTrue(web.chapters[0].body, web.chapters[0].body.contains("""fill="url(#paint)""""))
    }

    @Test
    fun `a place with letters past ASCII is pointed at with them escaped, and found`() = runTest {
        val file =
            markdown(
                """
                # Guide

                See [the café](#café).

                ## Café

                Crème.

                ### Crème brûlée

                Sweet.

                ## Thé

                Vert.
                """
                    .trimIndent(),
                "Guide.md",
            )

        val web = DocumentConverter.readMarkdown(file)

        val escaped = "chapter-002.xhtml#cr%C3%A8me-br%C3%BBl%C3%A9e"
        assertTrue(
            web.chapters[0].body,
            web.chapters[0].body.contains("""<a href="chapter-002.xhtml#caf%C3%A9">the café</a>"""),
        )
        assertTrue(web.chapters[1].body.contains("""<h3 id="crème-brûlée">"""))
        assertTrue(entryOf(web, "OEBPS/nav.xhtml").contains("""href="$escaped""""))
        assertTrue(entryOf(web, "OEBPS/toc.ncx").contains("""src="$escaped""""))
        val opening = BookOpener(RuntimeEnvironment.getApplication()).open(file.path)
        val publication = (opening as Opening.Ready).book
        val cafe = publication.tableOfContents.single().children.first()
        assertEquals("crème-brûlée", cafe.children.single().url().fragment)
        publication.close()
    }

    @Test
    fun `Markdown's front matter isn't part of the book, and gives its title`() {
        val yaml =
            DocumentConverter.readMarkdown(
                markdown(
                    """
                    ---
                    title: My note
                    tags: [games, guide]
                    ---

                    # Walkthrough

                    Go left.
                    """
                        .trimIndent()
                )
            )
        val toml =
            DocumentConverter.readMarkdown(
                markdown(
                    """
                    +++
                    title = "Tips & tricks" # a comment
                    draft = false
                    +++

                    Jump twice.
                    """
                        .trimIndent()
                )
            )

        assertEquals("My note", yaml.details.title)
        val body = yaml.chapters.single().body
        assertTrue(body, body.startsWith("""<h1 id="walkthrough">Walkthrough</h1>"""))
        assertFalse(body, body.contains("tags"))
        assertEquals("Tips & tricks", toml.details.title)
        assertEquals("<p>Jump twice.</p>", toml.chapters.single().body.trim())
    }

    @Test
    fun `front matter's title can be quoted, and a rule at the top isn't front matter`() {
        val quoted =
            DocumentConverter.readMarkdown(
                markdown(
                    """
                    ---
                    title: 'Quoted: yes'
                    ...
                    Words.
                    """
                        .trimIndent()
                )
            )
        val rule =
            DocumentConverter.readMarkdown(
                markdown(
                    """
                    ---

                    No front matter.

                    ---

                    The end.
                    """
                        .trimIndent()
                )
            )

        assertEquals("Quoted: yes", quoted.details.title)
        val ruled = rule.chapters.single().body
        assertTrue(ruled, ruled.contains("<hr />\n<p>No front matter.</p>\n<hr />"))
    }

    @Test
    fun `headings get the ids GitHub gives them, letter by letter, marks and all`() {
        val accent = Char(0x301)
        val deseret = String(Character.toChars(0x10400))

        val web =
            DocumentConverter.readMarkdown(
                markdown(
                    """
                    ## परिचय

                    क

                    ## Cafe$accent au lait

                    x

                    ## ${deseret}bc_1-2!

                    y
                    """
                        .trimIndent()
                )
            )

        assertEquals(
            listOf("परिचय", "cafe$accent-au-lait", "${String(Character.toChars(0x10428))}bc_1-2"),
            idsOf(web),
        )
    }

    @Test
    fun `a Notion page splits at its headings, inside its article`() {
        val web =
            DocumentConverter.readHtml(
                html(
                    """<html><body><article id="page" class="page sans">""" +
                        """<header><h1 class="page-title">Notes</h1></header><div class="page-body">""" +
                        """<h1 id="one">One</h1><p>x</p><h1 id="two">Two</h1><p>y</p></div>""" +
                        """</article></body></html>"""
                )
            )

        assertEquals(listOf("Notes", "Two"), web.chapters.map { it.title })
        assertEquals(
            """<article id="page" class="page sans"><header>""" +
                """<h1 class="page-title" id="notes">Notes</h1></header>""" +
                """<div class="page-body"><h1 id="one">One</h1><p>x</p></div></article>""",
            web.chapters[0].body,
        )
        assertEquals(
            """<article id="page" class="page sans"><div class="page-body">""" +
                """<h1 id="two">Two</h1><p>y</p></div></article>""",
            web.chapters[1].body,
        )
        assertEquals(
            listOf("chapter-001.xhtml", "chapter-001.xhtml#one", "chapter-002.xhtml"),
            web.contents.map { it.href },
        )
    }

    @Test
    fun `a Word document's sections split at their headings, each keeping its section`() {
        val web =
            DocumentConverter.readHtml(
                html(
                    """<html><body lang=EN-ZA><div class=WordSection1><h1>One</h1><p>x</p></div>""" +
                        """<br clear=all style='page-break-before:always'>""" +
                        """<div class=WordSection2><h1>Two</h1><p>y</p></div></body></html>"""
                )
            )

        assertEquals(listOf("One", "Two"), web.chapters.map { it.title })
        assertEquals(
            """<div class="WordSection1"><h1 id="one">One</h1><p>x</p></div><br style="page-break-before:always" />""",
            web.chapters[0].body,
        )
        assertEquals(
            """<div class="WordSection2"><h1 id="two">Two</h1><p>y</p></div>""",
            web.chapters[1].body,
        )
        assertEquals(
            listOf("""lang="EN-ZA"""", """lang="EN-ZA""""),
            web.chapters.map { it.bodyAttributes },
        )
    }

    @Test
    fun `sections, as pandoc, Quarto and Sphinx write them, split one to a chapter`() {
        val pandoc =
            DocumentConverter.readHtml(
                html(
                    """<html><body><section id="intro" class="level2"><h2>Intro</h2><p>x</p></section>""" +
                        """<section id="usage" class="level2"><h2>Usage</h2>""" +
                        """<p>See <a href="#intro">the intro</a>.</p></section></body></html>"""
                )
            )
        val sphinx =
            DocumentConverter.readHtml(
                html(
                    """<html><body><div class="document"><div class="body">""" +
                        """<div class="section" id="a"><h1>A</h1><p>x</p>""" +
                        """<div class="section" id="a1"><h2>A1</h2><p>y</p></div></div>""" +
                        """<div class="section" id="b"><h1>B</h1><p>z</p></div>""" +
                        """</div></div></body></html>"""
                )
            )

        assertEquals(listOf("Intro", "Usage"), pandoc.chapters.map { it.title })
        assertEquals(
            """<section id="intro" class="level2"><h2 id="intro-1">Intro</h2><p>x</p></section>""",
            pandoc.chapters[0].body,
        )
        assertTrue(
            pandoc.chapters[1].body,
            pandoc.chapters[1].body.contains("""<a href="chapter-001.xhtml#intro">the intro</a>"""),
        )
        assertEquals(listOf("A", "B"), sphinx.chapters.map { it.title })
        assertEquals(
            """<div class="document"><div class="body"><div class="section" id="b">""" +
                """<h1 id="b-1">B</h1><p>z</p></div></div></div>""",
            sphinx.chapters[1].body,
        )
    }

    @Test
    fun `a page with each block in its own element, as Obsidian's, splits at its headings`() {
        val web =
            DocumentConverter.readHtml(
                html(
                    """<html><body><div class="markdown-preview-section"><div><h2>One</h2></div>""" +
                        """<div><p>x</p></div><div><h2>Two</h2></div><div><p>y</p></div>""" +
                        """</div></body></html>"""
                )
            )

        assertEquals(listOf("One", "Two"), web.chapters.map { it.title })
        assertEquals(
            """<div class="markdown-preview-section"><div><h2 id="two">Two</h2></div><div><p>y</p></div></div>""",
            web.chapters[1].body,
        )
    }

    @Test
    fun `a page's direction and language are kept in every chapter, on its body and wrappers`() {
        val hebrew =
            DocumentConverter.readHtml(
                html(
                    """<html dir="rtl" lang="he"><body><div dir="rtl" lang="he" class="text">""" +
                        """<h1>א</h1><p>x</p><h1>ב</h1><p>y</p></div></body></html>"""
                )
            )
        val mixed =
            DocumentConverter.readHtml(
                html("""<html lang="en"><body lang="de" dir="ltr"><p>Ja</p></body></html>""")
            )

        assertEquals(2, hebrew.chapters.size)
        for (chapter in hebrew.chapters) {
            assertEquals("""dir="rtl"""", chapter.bodyAttributes)
            assertTrue(
                chapter.body,
                chapter.body.startsWith("""<div dir="rtl" lang="he" class="text">"""),
            )
        }
        assertEquals("""dir="ltr" lang="de"""", mixed.chapters.single().bodyAttributes)
    }

    @Test
    fun `an SVG picture from the document's folder comes in drawn as a page's drawing is`() {
        val guide = folder.newFolder("guide")
        File(guide, "map.svg")
            .writeText(
                """<?xml version="1.0"?>
<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 10 10" onload="alert(1)"><script>alert(2)</script>
<style>.land { fill: green; } .sea { background: url(https://evil.example/sea.png); }</style>
<rect class="land" width="10" height="10"/><image href="https://evil.example/x.png"/><foreignObject><p>z</p></foreignObject></svg>"""
            )
        File(guide, "fake.svg").writeText("Just words")

        val web =
            DocumentConverter.readMarkdown(
                Samples.text(File(guide, "Guide.md"), "![Map](map.svg) ![Fake](fake.svg)")
            )

        val drawing = web.resources.single()
        assertEquals("images/picture-1.svg" to "image/svg+xml", drawing.name to drawing.mediaType)
        val svg = drawing.read().decodeToString()
        for (gone in listOf("alert", "onload", "evil.example", "foreignObject", "script")) {
            assertFalse(svg, svg.contains(gone))
        }
        assertTrue(
            svg,
            svg.startsWith("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 10 10">"""),
        )
        assertTrue(svg, svg.contains(".land { fill: green; }"))
        assertTrue(svg, svg.contains("""<rect class="land" width="10" height="10""""))
        val body = web.chapters.single().body
        assertTrue(body, body.contains("""<img src="images/picture-1.svg" alt="Map" /> Fake"""))
    }

    @Test
    fun `Markdown has GitHub's struck words, bare links, task lists and footnotes`() {
        val web =
            DocumentConverter.readMarkdown(
                markdown(
                    """
                    ~~Old~~ news at https://example.com/news or www.example.org.

                    - [ ] Pack
                    - [x] Book

                    A claim.[^1] Packed ☑, and back ↩.

                    [^1]: The source.
                    """
                        .trimIndent()
                )
            )

        val body = web.chapters.single().body
        assertTrue(
            body,
            body.contains(
                """<del>Old</del> news at """ +
                    """<a href="https://example.com/news">https://example.com/news</a> or """ +
                    """<a href="http://www.example.org">www.example.org</a>."""
            ),
        )
        // Boxes drawn in the page's colour, which every reader shows the same, and say in words,
        // in place of their items' bullets.
        assertTrue(
            body,
            body.contains(
                """<li class="kendai-task-item">""" +
                    """<span class="kendai-task" role="img" aria-label="Not done"></span> Pack</li>"""
            ),
        )
        assertTrue(
            body,
            body.contains(
                """<li class="kendai-task-item"><span class="kendai-task kendai-task-done" """ +
                    """role="img" aria-label="Done"></span> Book</li>"""
            ),
        )
        assertTrue(web.styles, web.styles.contains(".kendai-task {"))
        assertTrue(web.styles, web.styles.contains(".kendai-task-done::after {"))
        assertTrue(web.styles, web.styles.contains(".kendai-task-item { list-style-type: none; }"))
        // An author's own characters are as they wrote them.
        assertTrue(body, body.contains("Packed ☑, and back ↩."))
        assertFalse(body, body.contains(Char(0xFE0E)))
        assertTrue(
            body,
            body.contains(
                """<sup class="footnote-ref"><a href="chapter-001.xhtml#fn-1" id="fnref-1">1</a></sup>"""
            ),
        )
        assertTrue(body, body.contains("""<li id="fn-1">"""))
        // An arrow no font draws as an emoji, saying where it leads in words.
        assertTrue(
            body,
            body.contains(
                """<a href="chapter-001.xhtml#fnref-1" class="footnote-backref" """ +
                    """aria-label="Back to reference 1">↑</a>"""
            ),
        )
    }

    @Test
    fun `a task list's items show their boxes rather than bullets, however the list is written`() {
        val loose =
            DocumentConverter.readMarkdown(
                markdown(
                    """
                    - [ ] Water the sage

                    - [x] Feed the cat

                    - Rest
                    """
                        .trimIndent()
                )
            )
        val written =
            DocumentConverter.readHtml(
                html(
                    """<html><body><ul class="contains-task-list">""" +
                        """<li class="task-list-item"><input type="checkbox" disabled> GitHub's</li>""" +
                        """<li><label><input type="checkbox" checked>Pandoc's</label></li>""" +
                        """<li> <p><input type="checkbox"> In a paragraph</p></li>""" +
                        """<li>Not <input type="checkbox"> first</li>""" +
                        """<li><p>Nested</p><ul><li><input type="checkbox"> inside</li></ul></li>""" +
                        """</ul></body></html>"""
                )
            )

        val box = """<span class="kendai-task" role="img" aria-label="Not done"></span>"""
        val done =
            """<span class="kendai-task kendai-task-done" role="img" aria-label="Done"></span>"""
        val paragraphs = loose.chapters.single().body
        val items = Regex("""<li class="kendai-task-item">""").findAll(paragraphs).count()
        assertEquals(paragraphs, 2, items)
        // Beside its words, as GitHub has it, not on a line of its own above them.
        assertTrue(paragraphs, paragraphs.contains("<p>$box Water the sage</p>"))
        // An item without a box keeps its bullet.
        assertTrue(paragraphs, Regex("""<li>\s*<p>Rest</p>""").containsMatchIn(paragraphs))
        val body = written.chapters.single().body
        assertTrue(
            body,
            body.contains("""<li class="task-list-item kendai-task-item">$box GitHub's"""),
        )
        assertTrue(body, body.contains("""<li class="kendai-task-item">${done}Pandoc's</li>"""))
        assertTrue(body, body.contains("""<li class="kendai-task-item"> <p>$box In a paragraph"""))
        assertTrue(body, body.contains("""<li>Not $box first</li>"""))
        // The item a box starts is the one it's in, not the one around that.
        assertTrue(
            body,
            body.contains("""<li><p>Nested</p><ul><li class="kendai-task-item">$box inside</li>"""),
        )
    }

    @Test
    fun `footnotes' links back are arrows no font draws as an emoji, however they're written`() {
        val web =
            DocumentConverter.readHtml(
                html(
                    """<html><body><p>Words<a href="#fn1" id="ref1">1</a>.</p>""" +
                        """<p id="fn1">A note. <a href="#ref1" class="footnote-back" """ +
                        """role="doc-backlink">↩︎</a> """ +
                        """<a href="#ref1" class="reversefootnote">↩</a> """ +
                        """<a href="#ref1">↩</a></p></body></html>"""
                )
            )

        val body = web.chapters.single().body
        val back = """<a href="chapter-001.xhtml#ref1""""
        assertTrue(body, body.contains("""$back class="footnote-back">↑</a>"""))
        assertTrue(body, body.contains("""$back class="reversefootnote">↑</a>"""))
        // A link that's no footnote's way back is as its author wrote it.
        assertTrue(body, body.contains("""$back>↩</a>"""))
    }

    @Test
    fun `old elements come in as their new ones, and one that gives way keeps its id`() {
        val web =
            DocumentConverter.readHtml(
                html(
                    """<html><body><p><tt>code</tt> <strike>gone</strike> """ +
                        """<font id="f1" color="red">red</font></p><center>Middle</center>""" +
                        """<xmp><b>shown</b></xmp><noembed><i>never</i></noembed>""" +
                        """<listing><b>bold</b></listing><plaintext><i>all</i></body></html>"""
                )
            )

        val body = web.chapters.single().body
        assertTrue(
            body,
            body.contains("""<p><code>code</code> <s>gone</s> <span id="f1"></span>red</p>"""),
        )
        assertTrue(body, body.contains("""<div class="kendai-centre">Middle</div>"""))
        assertTrue(body, body.contains("<pre>&lt;b&gt;shown&lt;/b&gt;</pre>"))
        assertTrue(body, body.contains("<pre><b>bold</b></pre>"))
        assertTrue(
            body,
            body.contains("<pre>&lt;i&gt;all&lt;/i&gt;&lt;/body&gt;&lt;/html&gt;</pre>"),
        )
        assertFalse(body, body.contains("never"))
        assertTrue(web.styles, web.styles.contains(".kendai-centre"))
    }
}
