package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.MAX_ENTRY_BYTES
import io.github.frankgrobbelaar.kendai.library.readUpTo
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Entities
import org.jsoup.nodes.TextNode
import org.jsoup.parser.ParseSettings
import org.jsoup.parser.Tag

/**
 * A web page's body copied into a book's page, element by element, keeping only what [Markup]
 * keeps, so nothing in it runs or fetches anything. An element it doesn't keep gives way to what's
 * in it, as a form, a video or one whose name has a namespace prefix does, unless it's one that
 * goes with what's in it, as a script or a frame does. Comments go, as do the attributes it doesn't
 * keep and styles that would fetch something ([DocumentStyles.fetches]).
 *
 * A link stays one if it leads to the web, an email address or a place in the document, which is
 * pointed at its chapter later; any other becomes a span, keeping its id and words. A picture comes
 * from the document's own folder, packed into the book, or is a `data:` one; any other leaves its
 * words. SVG and MathML, and HTML inside them, say which language they're in, so XHTML draws them.
 */
internal class BodyCopy(
    folder: File,
    /** The document's file's name, which a link to a place in the document may give. */
    private val fileName: String,
    /** Told how far the copy has got, from 0 to 1. */
    private val progress: (Float) -> Unit,
) {
    private val found = DocumentPictures(folder)
    private var elements = 1
    private var copied = 0

    /** The pictures the copy shows, packed into the book as they were met. */
    val pictures: List<Resource>
        get() = found.packed

    /** A copy of [body], in a page of its own, written as XHTML. */
    fun of(body: Element): Element {
        val page = Document.createShell("")
        page
            .outputSettings()
            .syntax(Document.OutputSettings.Syntax.xml)
            .escapeMode(Entities.EscapeMode.xhtml)
            .charset(Charsets.UTF_8)
            .prettyPrint(false)
        elements = body.allElements.size
        copyChildren(body, page.body())
        return page.body()
    }

    private fun copyChildren(from: Element, into: Element) {
        for (node in from.childNodes()) {
            // Comments, a script's or style's data and XML's processing instructions aren't
            // copied: XML refuses comments HTML allows, such as one holding "--".
            when (node) {
                is TextNode -> into.appendChild(TextNode(node.wholeText))
                is Element -> copy(node, into)
            }
        }
    }

    private fun copy(element: Element, into: Element) {
        if (++copied % REPORT_EVERY == 0) progress(copied.toFloat() / elements)
        val markup = Markup.of(element.tag().namespace()) ?: Markup.HTML
        val name = element.tagName()
        val kept = markup.element(name)
        when {
            markup.drops(name.substringAfterLast(':')) -> Unit
            kept == null -> copyChildren(element, into)
            markup === Markup.HTML && kept == "a" -> link(element, into)
            markup === Markup.HTML && kept == "img" -> picture(element, into)
            markup === Markup.SVG && kept == "image" -> drawnPicture(element, into)
            else -> copyChildren(element, kept(element, kept, markup, into))
        }
    }

    /** [element] as the element [name] that [markup] keeps, at the end of [into]. */
    private fun kept(element: Element, name: String, markup: Markup, into: Element): Element {
        val copy = start(name, markup, into)
        // A drawing's parts can point at each other, as a gradient does at the one it extends.
        if (markup === Markup.SVG && name in POINTING) {
            val href = hrefIn(element)
            if (href.startsWith("#")) copy.attributes().put("href", href)
        }
        attributes(element, markup, copy)
        return copy
    }

    /** A new element [name] of [markup] at the end of [into]. */
    private fun start(name: String, markup: Markup, into: Element): Element {
        val element = Element(Tag.valueOf(name, markup.namespace, ParseSettings.preserveCase), "")
        into.appendChild(element)
        // XHTML has no other way to tell a drawing or an equation in a page, or the HTML in an
        // equation's words, from the language around it.
        if (into.tag().namespace() != markup.namespace) {
            element.attributes().put("xmlns", markup.namespace)
        }
        return element
    }

    /**
     * Copies [from]'s attributes that [markup] keeps to [to], named as it writes them, but not a
     * style that would fetch something; `xml:lang` stands in for a missing `lang`.
     */
    private fun attributes(from: Element, markup: Markup, to: Element) {
        for (attribute in from.attributes()) {
            val name = markup.attribute(attribute.key)
            if (name != null && !fetches(markup, name, attribute.value)) {
                to.attributes().put(name, attribute.value)
            }
        }
        val language = from.attr("xml:lang")
        if (to.attr("lang").isBlank() && language.isNotBlank())
            to.attributes().put("lang", language)
    }

    /** Whether [markup]'s attribute [name] would fetch something: a style, or SVG's paint. */
    private fun fetches(markup: Markup, name: String, value: String): Boolean =
        (name == "style" || markup === Markup.SVG) && DocumentStyles.fetches(value)

    /**
     * A link to the web, an email address or a place in the document; any other, as to another file
     * or a script, becomes a span with its id and words. An old anchor's name becomes its id.
     */
    private fun link(a: Element, into: Element) {
        val href = if (a.hasAttr("href")) hrefOf(urlOf(a.attr("href"))) else null
        val copy = start(if (href == null && a.hasAttr("href")) "span" else "a", Markup.HTML, into)
        href?.let { copy.attributes().put("href", it) }
        attributes(a, Markup.HTML, copy)
        val anchor = a.attr("name")
        if (copy.id().isEmpty() && anchor.isNotBlank()) copy.attributes().put("id", anchor)
        copyChildren(a, copy)
    }

    /**
     * Where a link to [url] leads in the book: to the web or an email address, as it is; to a place
     * in the document, however it names the document, as `#` and the place; or nowhere.
     */
    private fun hrefOf(url: String): String? {
        val path = url.substringBefore('#').substringBefore('?')
        return when {
            OUTSIDE.containsMatchIn(url) -> url
            '#' in url && (path.isEmpty() || percentDecoded(path.removePrefix("./")) == fileName) ->
                "#" + url.substringAfter('#')
            else -> null
        }
    }

    /** A picture from the document's folder, or a `data:` one; any other leaves its words. */
    private fun picture(img: Element, into: Element) {
        val src = urlOf(img.attr("src"))
        val shown = if (src.startsWith(DATA_PICTURE, ignoreCase = true)) src else found.nameOf(src)
        if (shown == null) {
            into.appendChild(TextNode(img.attr("alt")))
        } else {
            val copy = start("img", Markup.HTML, into)
            copy.attributes().put("src", shown)
            attributes(img, Markup.HTML, copy)
        }
    }

    /** A drawing's picture, if it's a `data:` one; any other would be fetched, so it goes. */
    private fun drawnPicture(image: Element, into: Element) {
        val href = hrefIn(image)
        if (href.startsWith(DATA_PICTURE, ignoreCase = true)) {
            val copy = start("image", Markup.SVG, into)
            copy.attributes().put("href", href)
            attributes(image, Markup.SVG, copy)
        }
    }

    /** A drawing's part's link, written as SVG 2 or as XLink writes it. */
    private fun hrefIn(element: Element): String =
        urlOf(element.attr("href").ifEmpty { element.attr("xlink:href") })

    private companion object {
        /** How many elements are copied between reports of how far the copy has got. */
        const val REPORT_EVERY = 1000

        /** The parts of a drawing that can point at another part of it. */
        val POINTING = setOf("use", "textPath", "linearGradient", "radialGradient", "pattern")
    }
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

    /** The file at [src] in the document's folder, or null if there's none there. */
    private fun fileOf(src: String): File? {
        val path = pathOf(src) ?: return null
        return try {
            File(root, path).canonicalFile.takeIf {
                it.isFile && it.path.startsWith(root.path + File.separator)
            }
        } catch (_: IOException) {
            // A path no file can have, as one holding a NUL does.
            null
        }
    }

    /** Packs [picture], if it is one, telling what it is from its first bytes. */
    private fun pack(picture: File): String? {
        val type = typeOf(picture) ?: return null
        val name = "images/picture-${packed.size + 1}.${extensionOf(type)}"
        packed += Resource(name, type) { picture.readBytes() }
        return name
    }

    /**
     * What kind of picture [picture] is, or null if it's none a book shows, or too big to read, or
     * can't be read.
     */
    private fun typeOf(picture: File): String? =
        try {
            picture
                .takeIf { it.length() <= MAX_ENTRY_BYTES }
                ?.inputStream()
                ?.use { pictureTypeOf(it.readUpTo(SNIFFED)) }
        } catch (_: IOException) {
            null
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

/**
 * [url] as a browser's URL parser reads it: without the spaces and control characters around it, or
 * the tabs and line breaks in it, so a script hidden behind them is seen for what it is.
 */
private fun urlOf(url: String): String =
    url.trim { it <= ' ' }.filterNot { it == '\t' || it == '\n' || it == '\r' }

/** [text] with its %-escapes read as UTF-8, as a link's place in a page is, or as it is if bad. */
internal fun percentDecoded(text: String): String =
    try {
        URLDecoder.decode(text.replace("+", "%2B"), "UTF-8")
    } catch (_: IllegalArgumentException) {
        text
    }

/** How a `data:` URL holding a picture starts. */
internal const val DATA_PICTURE = "data:image/"

/** How much of a file is read to tell what kind of picture it is. */
private const val SNIFFED = 16

private val OUTSIDE = Regex("^(https?|mailto):", RegexOption.IGNORE_CASE)
private val SCHEME = Regex("^[a-z][a-z0-9+.-]*:", RegexOption.IGNORE_CASE)
