package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.MAX_ENTRY_BYTES
import io.github.frankgrobbelaar.kendai.library.PlainText
import io.github.frankgrobbelaar.kendai.library.readUpTo
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder
import org.jsoup.Jsoup
import org.jsoup.nodes.DataNode
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Entities
import org.jsoup.nodes.TextNode
import org.jsoup.parser.ParseSettings
import org.jsoup.parser.Tag

/**
 * A web page's body copied into a book's page, element by element, keeping only what [Markup]
 * keeps, so nothing in it runs or fetches anything. An element it doesn't keep gives way to what's
 * in it, as a form, a video or one whose name has a namespace prefix does, leaving its id on an
 * empty span for links to find, unless it's one that goes with what's in it, as a script or a frame
 * does; but a checkbox, as a task list has, shows as ☐ or ☑. Comments go, as do the attributes it
 * doesn't keep and styles that would fetch something ([DocumentStyles.inAttribute]).
 *
 * A link stays one if it leads to the web, an email address or a place in the document, which is
 * pointed at its chapter later. Any other, and an anchor that leads nowhere, becomes a span, or a
 * div if it holds blocks ([deadLinkName]), keeping its id and what's in it: Readium takes a tap on
 * any `<a>` for a link's, so it wouldn't turn the page. A picture comes from the document's own
 * folder, packed into the book, or is a `data:` one of a kind that only shows itself
 * ([isRasterData]); any other leaves its words. SVG and MathML, and HTML inside them, say which
 * language they're in, so XHTML draws them.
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
            // Comments, data, as a script's or a style's is, and XML's processing instructions
            // aren't copied: XML refuses comments HTML allows, such as one holding "--". An <xmp>
            // holds data too, but shows it: its markup, as it's written.
            when (node) {
                is TextNode -> into.appendChild(TextNode(node.wholeText))
                is DataNode ->
                    if (from.normalName() == "xmp") into.appendChild(TextNode(node.wholeData))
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
            markup.drops(name.substringAfterLast(':')) -> dropped(element, markup, into)
            kept == null -> givesWay(element, markup, into)
            markup === Markup.HTML && kept == "a" -> link(element, into)
            markup === Markup.HTML && kept == "img" -> picture(element, into)
            markup === Markup.SVG && kept == "image" -> drawnPicture(element, into)
            else -> copyChildren(element, kept(element, kept, markup, into))
        }
    }

    /** What a dropped [element] leaves: nothing, but a checkbox, which shows as ☐ or ☑. */
    private fun dropped(element: Element, markup: Markup, into: Element) {
        val checkbox =
            markup === Markup.HTML &&
                element.normalName() == "input" &&
                element.attr("type").trim().equals("checkbox", ignoreCase = true)
        if (checkbox) into.appendChild(TextNode(if (element.hasAttr("checked")) "☑" else "☐"))
    }

    /** What's in [element], which gives way to it, after its id, on an empty span, if it's HTML. */
    private fun givesWay(element: Element, markup: Markup, into: Element) {
        val id = element.id()
        if (markup === Markup.HTML && id.isNotBlank()) {
            start("span", Markup.HTML, into).attributes().put("id", id)
        }
        copyChildren(element, into)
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
        // An old page's centred block, kept as a div, is centred by kendai's style.
        if (markup === Markup.HTML && element.normalName() == "center") copy.addClass(CENTRED)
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
     * Copies [from]'s attributes that [markup] keeps to [to], named as it writes them; a style, or
     * any of a drawing's, as XML will read it, unless it would fetch something read that way.
     * `xml:lang` stands in for a missing `lang`.
     */
    private fun attributes(from: Element, markup: Markup, to: Element) {
        for (attribute in from.attributes()) {
            val name = markup.attribute(attribute.key) ?: continue
            val value =
                if (name == "style" || markup === Markup.SVG) {
                    DocumentStyles.inAttribute(attribute.value)
                } else {
                    attribute.value
                }
            if (value != null) to.attributes().put(name, value)
        }
        val language = from.attr("xml:lang")
        if (to.attr("lang").isBlank() && language.isNotBlank())
            to.attributes().put("lang", language)
    }

    /**
     * A link to the web, an email address or a place in the document; any other, as to another file
     * or a script, and an anchor, become a span or a div ([deadLinkName]) with their ids and what's
     * in them. An old anchor's name becomes its id.
     */
    private fun link(a: Element, into: Element) {
        val href = if (a.hasAttr("href")) hrefOf(urlOf(a.attr("href"))) else null
        val copy = start(if (href != null) "a" else a.deadLinkName(), Markup.HTML, into)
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

    /**
     * A picture from the document's folder, or a `data:` one of a kind that only shows itself; any
     * other leaves its words.
     */
    private fun picture(img: Element, into: Element) {
        val src = urlOf(img.attr("src"))
        val shown = if (isRasterData(src)) src else found.nameOf(src)
        if (shown == null) {
            into.appendChild(TextNode(img.attr("alt")))
        } else {
            val copy = start("img", Markup.HTML, into)
            copy.attributes().put("src", shown)
            attributes(img, Markup.HTML, copy)
        }
    }

    /**
     * A drawing's picture, if it's a `data:` one of a kind that only shows itself; any other would
     * be fetched, or could fetch others, so it goes.
     */
    private fun drawnPicture(image: Element, into: Element) {
        val href = hrefIn(image)
        if (isRasterData(href)) {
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
 * they're met: those of a kind [pictureTypeOf] tells as they are, and SVG drawings as [drawingOf]
 * copies them. A document's pictures from anywhere else, as on the web, can't come into the book.
 * Each is read only as the book is packed, so they needn't all be in memory at once.
 */
private class DocumentPictures(private val folder: File) {
    private val root = folder.canonicalFile
    private val names = mutableMapOf<File, String?>()
    val packed = mutableListOf<Resource>()

    /** The name in the book of the picture at [src], or null if it can't come into the book. */
    fun nameOf(src: String): String? {
        val picture = fileOf(src) ?: return null
        // One that can't come in is remembered too, so it's only looked at once.
        if (picture !in names) names[picture] = pack(picture)
        return names[picture]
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
        packed += Resource(name, type) { bytesOf(picture, type) }
        return name
    }

    /**
     * What kind of picture [picture] is, or null if it's none a book shows, or too big to read, or
     * can't be read: one [pictureTypeOf] tells, or an SVG file with a drawing near its start.
     */
    private fun typeOf(picture: File): String? =
        try {
            picture
                .takeIf { it.length() <= MAX_ENTRY_BYTES }
                ?.inputStream()
                ?.use { it.readUpTo(HEAD) }
                ?.let { head ->
                    pictureTypeOf(head)
                        ?: DRAWING.takeIf {
                            picture.extension.equals("svg", ignoreCase = true) &&
                                SVG.containsMatchIn(head.decodeToString())
                        }
                }
        } catch (_: IOException) {
            null
        }

    /**
     * [picture]'s bytes as they're packed, a drawing's as [drawingOf] copies it. Throws an
     * IOException if it's grown past what a book holds since it was found, or can't be read, or
     * draws nothing.
     */
    private fun bytesOf(picture: File, type: String): ByteArray {
        val bytes = picture.inputStream().use { it.readUpTo(MAX_ENTRY_BYTES + 1, picture.length()) }
        if (bytes.size > MAX_ENTRY_BYTES) throw IOException("${picture.name} is too big now")
        if (type != DRAWING) return bytes
        val drawing =
            drawingOf(PlainText.htmlTextOf(bytes), folder)
                ?: throw IOException("${picture.name} draws nothing")
        return drawing.toByteArray()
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

    private companion object {
        /** How much of a file is read to tell what kind of picture it is. */
        const val HEAD = 16 * 1024

        /** Where an SVG file's drawing starts. */
        val SVG = Regex("""<svg[\s>]""", RegexOption.IGNORE_CASE)
    }
}

/**
 * The drawing an SVG file's [text] holds, as a book can take it: copied through the same allow-list
 * as a page's drawings, from [folder], with the file's own styles, as far as [DocumentStyles] keeps
 * them. Null if it holds none.
 */
private fun drawingOf(text: String, folder: File): String? {
    val file = Jsoup.parse(text)
    val styles = DocumentStyles.of(file)
    // The drawing alone is copied, as a page's body is, so nothing else in the file comes with it.
    val svg = file.body().selectFirst("svg") ?: return null
    val drawing = BodyCopy(folder, "") {}.of(Element("div").appendChild(svg)).child(0)
    if (styles.isNotEmpty()) {
        val style =
            Element(Tag.valueOf("style", Markup.SVG.namespace, ParseSettings.preserveCase), "")
        drawing.prependChild(style.appendChild(TextNode(styles)))
    }
    return drawing.outerHtml()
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

/** The class of an old page's centred block, which kendai's style centres. */
internal const val CENTRED = "kendai-centre"

private val OUTSIDE = Regex("^(https?|mailto):", RegexOption.IGNORE_CASE)
private val SCHEME = Regex("^[a-z][a-z0-9+.-]*:", RegexOption.IGNORE_CASE)
