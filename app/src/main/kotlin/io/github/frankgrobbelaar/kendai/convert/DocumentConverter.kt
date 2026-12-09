package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.BookDetails
import io.github.frankgrobbelaar.kendai.library.PlainText
import io.github.frankgrobbelaar.kendai.library.readUpTo
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URI
import java.net.URISyntaxException
import java.security.MessageDigest
import java.util.UUID
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.parser.Parser as MarkdownParser
import org.commonmark.renderer.html.HtmlRenderer
import org.jsoup.Jsoup
import org.jsoup.nodes.Attribute
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Entities
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.ParseSettings
import org.jsoup.parser.Parser

/**
 * Writes a Markdown or HTML document up as web pages. Markdown becomes HTML through commonmark,
 * with GitHub's tables. Either is then tidied with jsoup, so nothing in it runs and its pictures
 * come from its own folder, and split into chapters at its top headings. Its headings, to the third
 * level, make the contents.
 */
internal object DocumentConverter {
    /** Reads the Markdown document in [file], in the encoding it's in. */
    fun readMarkdown(file: File): WebBook {
        val bytes = file.readBytes()
        val html = RENDERER.render(MARKDOWN.parse(PlainText.textOf(bytes)))
        val page = Jsoup.parse(html, "", htmlParser())
        val title = page.body().selectFirst("h1")?.text()
        return DocumentWriter(file, bytes, page, title, language = null).write()
    }

    /** Reads the HTML page in [file], in the encoding it says it's in, or else UTF-8. */
    fun readHtml(file: File): WebBook {
        val bytes = file.readBytes()
        val page = Jsoup.parse(ByteArrayInputStream(bytes), null, "", htmlParser())
        val title = page.title().ifBlank { page.body().selectFirst("h1")?.text() }
        val language = page.selectFirst("html")?.attr("lang")
        return DocumentWriter(file, bytes, page, title, language).write()
    }

    /** HTML read as a browser reads it, keeping attributes' case, as SVG's `viewBox` needs. */
    private fun htmlParser(): Parser = Parser.htmlParser().settings(ParseSettings(false, true))

    private val EXTENSIONS = listOf(TablesExtension.create())
    private val MARKDOWN = MarkdownParser.builder().extensions(EXTENSIONS).build()
    private val RENDERER = HtmlRenderer.builder().extensions(EXTENSIONS).build()
}

/** Writes up a document read as an HTML [page], from [file]'s [bytes]. */
private class DocumentWriter(
    private val file: File,
    private val bytes: ByteArray,
    private val page: Document,
    title: String?,
    language: String?,
) {
    private val title = title?.trim().orEmpty().ifEmpty { BookDetails.titleFromName(file.name) }
    private val language = language?.trim().orEmpty().ifEmpty { UNKNOWN_LANGUAGE }
    private val body = page.body()
    private val pictures = DocumentPictures(file.absoluteFile.parentFile ?: File("."))

    fun write(): WebBook {
        // The page's own styles go into the book's style sheet, after kendai's.
        val styles = page.select("style").joinToString("\n") { it.data() }
        tidy()
        nameHeadings()
        val parts = partsOf(body.childNodes().toList())
        val names = parts.indices.map(::chapterName)
        relink(chapterOfTargets(parts, names))
        page
            .outputSettings()
            .syntax(Document.OutputSettings.Syntax.xml)
            .escapeMode(Entities.EscapeMode.xhtml)
            .charset(Charsets.UTF_8)
            .prettyPrint(false)
        val chapters = parts.mapIndexed { i, part ->
            Chapter(names[i], titleOf(i, part), xhtmlOf(part))
        }
        return WebBook(
            details = WebDetails(title, identifierOf(bytes), language),
            chapters = chapters,
            resources = pictures.packed,
            contents = contentsOf(parts, names),
            style = DOCUMENT_STYLE + styles,
        )
    }

    /**
     * Takes away what would run, or fetch something, or can't come into the book, keeping the words
     * of what's around them: a form's, a video's.
     */
    private fun tidy() {
        body.select(TAKEN_AWAY).remove()
        body.select(UNWRAPPED).unwrap()
        for (element in body.allElements) {
            element
                .attributes()
                .filter { it.isUnsafe() }
                .map { it.key }
                .forEach(element::removeAttr)
        }
        for (img in body.select("img")) show(img)
    }

    /** Shows [img]'s picture from the book, or its words if it's a picture kendai can't pack. */
    private fun show(img: Element) {
        val src = img.attr("src").trim()
        if (src.startsWith("data:image/", ignoreCase = true)) return
        val name = pictures.nameOf(src)
        if (name != null) img.attr("src", name) else img.replaceWith(TextNode(img.attr("alt")))
    }

    /** Gives every heading without an id one, as GitHub does, so links and the contents can. */
    private fun nameHeadings() {
        val taken = body.select("[id]").mapTo(mutableSetOf()) { it.id() }
        for (heading in body.select(HEADINGS)) {
            if (heading.id().isNotEmpty()) continue
            val base = slugOf(heading.text()).ifEmpty { "heading" }
            var id = base
            var more = 0
            while (id in taken) id = "$base-${++more}"
            taken += id
            heading.id(id)
        }
    }

    /**
     * The page's [nodes] in chapters, split at the top headings that come more than once, as a
     * document's sections' do; a heading on its own, as a document's title often is, starts the
     * chapter after it. A page whose headings are all inside other elements, as a web page's often
     * are, is one chapter.
     */
    private fun partsOf(nodes: List<Node>): List<List<Node>> {
        val tag =
            SPLIT_AT.firstOrNull { tag -> nodes.count { it.isElement(tag) } > 1 }
                ?: return listOf(nodes)
        val split = mutableListOf(mutableListOf<Node>())
        for (node in nodes) {
            if (node.isElement(tag)) split += mutableListOf<Node>()
            split.last() += node
        }
        val parts = mutableListOf<List<Node>>()
        var held = emptyList<Node>()
        for (part in split) {
            held = held + part
            if (!held.isOnlyHeadings()) {
                parts += held
                held = emptyList()
            }
        }
        // Headings at the very end, with nothing after them, end the last chapter.
        if (parts.isEmpty()) parts += held else parts[parts.lastIndex] = parts.last() + held
        return parts
    }

    /** Where each id, and each old-style anchor's name, is: the chapter it's in. */
    private fun chapterOfTargets(
        parts: List<List<Node>>,
        names: List<String>,
    ): Map<String, String> = buildMap {
        parts.forEachIndexed { i, part ->
            for (node in part.filterIsInstance<Element>()) {
                for (target in node.select("[id], a[name]")) {
                    putIfAbsent(target.id().ifEmpty { target.attr("name") }, names[i])
                }
            }
        }
    }

    /**
     * Points each link within the page at the chapter its target is in. One to the web or an email
     * address stays as it is; any other would lead out of the book, and is left as its words.
     */
    private fun relink(chapterOf: Map<String, String>) {
        for (link in body.select("a[href], area[href]")) {
            val href = link.attr("href").trim()
            val target =
                when {
                    href.startsWith("#") -> chapterOf[href.drop(1)]?.let { it + href }
                    OUTSIDE.containsMatchIn(href) -> href
                    else -> null
                }
            if (target != null) link.attr("href", target) else link.unwrap()
        }
    }

    /** A chapter's title: its first heading, else the document's for the first, else its number. */
    private fun titleOf(index: Int, part: List<Node>): String {
        val heading = part.filterIsInstance<Element>().firstOrNull { it.isHeading() }
        return heading?.text()?.trim()?.ifEmpty { null }
            ?: if (index == 0) title else "${index + 1}"
    }

    /** [nodes] as XHTML, or as their words if they won't make XML however they're written. */
    private fun xhtmlOf(nodes: List<Node>): String {
        val xhtml = Xhtml.withoutRefused(nodes.joinToString("") { it.outerHtml() })
        return if (Xhtml.isWellFormed(PageParts(KENDAI_STYLES, "", xhtml))) {
            xhtml
        } else {
            "<p>${escape(nodes.joinToString(" ") { it.wordsOf() }.trim())}</p>"
        }
    }

    /**
     * The contents: the document's headings to the third level, each under the one before it of a
     * higher level; or the document's title, if it has none.
     */
    private fun contentsOf(parts: List<List<Node>>, names: List<String>): List<ContentsLine> {
        val headings = parts.flatMapIndexed { i, part ->
            val first = part.firstOrNull { it is Element }
            part
                .filterIsInstance<Element>()
                .flatMap { it.select(CONTENTS) }
                .filter { it.text().isNotBlank() }
                .map { heading ->
                    val href = if (heading === first) names[i] else "${names[i]}#${heading.id()}"
                    Heading(heading.normalName()[1].digitToInt(), heading.text().trim(), href)
                }
        }
        if (headings.isEmpty()) return listOf(ContentsLine(title, names.first()))
        val top = mutableListOf<Branch>()
        val open = ArrayDeque<Branch>()
        for (heading in headings) {
            while (open.isNotEmpty() && open.last().heading.level >= heading.level) {
                open.removeLast()
            }
            val branch = Branch(heading)
            (open.lastOrNull()?.under ?: top) += branch
            open += branch
        }
        return top.map { it.line() }
    }
}

/** A heading for the contents: how deep it is, its words, and where it is in the book. */
private class Heading(val level: Int, val title: String, val href: String)

/** A heading with the ones under it, as the contents are being put together. */
private class Branch(val heading: Heading) {
    val under = mutableListOf<Branch>()

    fun line(): ContentsLine = ContentsLine(heading.title, heading.href, under.map { it.line() })
}

/**
 * The pictures a document shows from its own [folder], or a folder in it, packed into the book as
 * they're met. A document's pictures from anywhere else, as on the web, can't come into the book.
 */
private class DocumentPictures(folder: File) {
    private val root = folder.canonicalFile
    private val names = mutableMapOf<File, String?>()
    val packed = mutableListOf<Resource>()

    /** The name in the book of the picture at [src], or null if it can't come into the book. */
    fun nameOf(src: String): String? {
        val picture = fileOf(src) ?: return null
        return names.getOrPut(picture) { pack(picture) }
    }

    private fun fileOf(src: String): File? {
        val path = pathOf(src) ?: return null
        val file = File(root, path).canonicalFile
        return file.takeIf { it.isFile && it.path.startsWith(root.path + File.separator) }
    }

    /** Packs [picture], if it is one, telling what it is from its first bytes. */
    private fun pack(picture: File): String? {
        val type = picture.inputStream().use { pictureTypeOf(it.readUpTo(SNIFFED)) } ?: return null
        val name = "images/picture-${packed.size + 1}.${extensionOf(type)}"
        packed += Resource(name, type) { picture.readBytes() }
        return name
    }

    /** The path [src] says, within the document's folder, or null if it's somewhere else. */
    private fun pathOf(src: String): String? {
        if (src.isEmpty() || src.startsWith("/") || SCHEME.containsMatchIn(src)) return null
        val bare = src.substringBefore('#').substringBefore('?')
        return try {
            URI(bare).path
        } catch (_: URISyntaxException) {
            // A path written as it is, spaces and all, as Markdown's often are.
            bare
        }
    }
}

/** Whether this is a [tag] element. */
private fun Node.isElement(tag: String): Boolean = this is Element && normalName() == tag

/** Whether this is a heading, of any level. */
private fun Node.isHeading(): Boolean = this is Element && normalName() in HEADING_TAGS

/** Whether these nodes are only headings and the spaces between them. */
private fun List<Node>.isOnlyHeadings(): Boolean = all {
    it.isHeading() || (it is TextNode && it.isBlank)
}

/** This node's words, as plain text. */
private fun Node.wordsOf(): String =
    when (this) {
        is Element -> text()
        is TextNode -> text()
        else -> ""
    }

/**
 * An attribute that runs something or fetches something: an event's, or a `javascript:` one other
 * than a link's, whose words are kept as the link is taken away.
 */
private fun Attribute.isUnsafe(): Boolean =
    key.startsWith("on", ignoreCase = true) ||
        key.lowercase() in DROPPED_ATTRIBUTES ||
        (!key.equals("href", ignoreCase = true) &&
            value.trim().startsWith("javascript:", ignoreCase = true))

/** A heading's id as GitHub makes it from its words, so links written for GitHub find it. */
private fun slugOf(words: String): String =
    words
        .lowercase()
        .filter { it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_' }
        .replace(' ', '-')

/** An id for a document made from its bytes, so the same document keeps one. */
private fun identifierOf(bytes: ByteArray): String =
    "urn:uuid:${UUID.nameUUIDFromBytes(MessageDigest.getInstance("SHA-1").digest(bytes))}"

private const val UNKNOWN_LANGUAGE = "und"

/** How much of a file is read to tell what kind of picture it is. */
private const val SNIFFED = 16

private val HEADING_TAGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
private val HEADINGS = HEADING_TAGS.joinToString(", ")

/** The headings the contents list. */
private const val CONTENTS = "h1, h2, h3"

/** The headings a document can be split into chapters at, the top level first. */
private val SPLIT_AT = listOf("h1", "h2", "h3")

/** What runs, or fetches something, or can't be shown from the book: gone, with what's in it. */
private const val TAKEN_AWAY =
    "script, noscript, style, template, iframe, frame, frameset, object, embed, applet, base, " +
        "link, meta, source, track, input, button, select, textarea, canvas"

/** What can't work in the book, though what's in it can still be read. */
private const val UNWRAPPED = "form, audio, video, picture"

private val DROPPED_ATTRIBUTES = setOf("srcset", "formaction", "action", "background")
private val OUTSIDE = Regex("^(https?|mailto):", RegexOption.IGNORE_CASE)
private val SCHEME = Regex("^[a-z][a-z0-9+.-]*:", RegexOption.IGNORE_CASE)

/** Kendai's few styles for what documents hold and books rarely do: tables and code. */
private const val DOCUMENT_STYLE =
    """table { border-collapse: collapse; margin: 1em 0; }
th, td { border: 1px solid currentColor; padding: 0.25em 0.5em; text-align: start; }
pre { white-space: pre-wrap; overflow-wrap: anywhere; }
code, pre { font-family: monospace; }
blockquote { margin: 1em 1.5em; }
"""
