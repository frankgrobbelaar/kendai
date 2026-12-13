package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.MAX_ENTRY_BYTES
import io.github.frankgrobbelaar.kendai.library.PlainText
import io.github.frankgrobbelaar.kendai.library.readUpTo
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder
import org.jsoup.nodes.DataNode
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Entities
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.ParseSettings
import org.jsoup.parser.Tag

/**
 * A web page's body copied into a book's page, element by element, keeping only what [Markup]
 * keeps, so nothing in it runs or fetches anything. An element it doesn't keep gives way to what's
 * in it, as a form, a video or one whose name has a namespace prefix does, leaving its id on an
 * empty span for links to find, unless it's one that goes with what's in it, as a script or a frame
 * does; but a checkbox, as a task list has, shows as a box ([taskBox]). Comments go, as do the
 * attributes it doesn't keep, styles that would fetch something ([DocumentStyles.inAttribute]), and
 * a direction or a language a browser wouldn't read as one ([directionOf], [languageTagOf]).
 *
 * A link stays one if it leads to the web, an email address or a place in the document, which is
 * pointed at its chapter later. Any other, and an anchor that leads nowhere, becomes a span, or a
 * div if it holds blocks ([deadLinkName]), keeping its id and what's in it: Readium takes a tap on
 * any `<a>` for a link's, so it wouldn't turn the page. A footnote's link back points up
 * ([backLink]). A picture comes from the document's own folder, packed into the book, or is a
 * `data:` one of a kind that only shows itself ([isRasterData]); any other leaves its words. SVG
 * and MathML, and HTML inside them, say which language they're in, so XHTML draws them.
 */
internal class BodyCopy(
    /**
     * The document's folder, where the pictures it shows are; null for a drawing's copy, which
     * shows none from files, so a drawing can't show itself, or a picture that's never packed.
     */
    folder: File?,
    /** The document's file's name, which a link to a place in the document may give. */
    private val fileName: String,
    /** Told how far the copy has got, from 0 to 1. */
    private val progress: (Float) -> Unit,
) {
    private val found = folder?.let { DocumentPictures(it, ::tick) }
    private var elements = 1
    private var copied = 0

    /** How many characters of attributes have been checked since the copy last told how far. */
    private var checked = 0

    /** The pictures the copy shows, packed into the book as they were met. */
    val pictures: List<Resource>
        get() = found?.packed.orEmpty()

    /** Tells again how far the copy has got, as a long step, such as a drawing's, goes on. */
    private fun tick() = progress(copied.toFloat() / elements)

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
        val kept = keptAs(markup, name, into)
        when {
            markup.drops(name.substringAfterLast(':')) -> dropped(element, markup, into)
            kept == null -> givesWay(element, markup, into)
            markup === Markup.HTML && kept == "a" -> link(element, into)
            markup === Markup.HTML && kept == "img" -> picture(element, into)
            markup === Markup.SVG && kept == "image" -> drawnPicture(element, into)
            else -> copyChildren(element, kept(element, kept, markup, into))
        }
    }

    /** What a dropped [element] leaves: nothing, but a checkbox, which shows as a box. */
    private fun dropped(element: Element, markup: Markup, into: Element) {
        val checkbox =
            markup === Markup.HTML &&
                element.normalName() == "input" &&
                element.attr("type").trim().equals("checkbox", ignoreCase = true)
        if (checkbox) taskBox(done = element.hasAttr("checked"), into)
    }

    /**
     * A task's box, ticked if it's [done], at the end of [into]: drawn by kendai's style in the
     * page's colour, so every reader shows the same, rather than as a character a font can draw as
     * an emoji; and said in words, rather than as the name of a character. A box that starts its
     * list item shows in place of the item's bullet, as GitHub has it.
     */
    private fun taskBox(done: Boolean, into: Element) {
        itemStartedAt(into)?.addClass(TASK_ITEM)
        val box = start("span", Markup.HTML, into).attributes()
        box.put("class", if (done) "$TASK $TASK_DONE" else TASK)
        box.put("role", "img")
        box.put("aria-label", if (done) "Done" else "Not done")
    }

    /**
     * The list item that what comes next at the end of [into] starts, if nothing that shows comes
     * before it there. What's been copied so far is all there is before it.
     */
    private fun itemStartedAt(into: Element): Element? {
        if (into.childNodes().any(::shows)) return null
        val item = into.closest("li") ?: return null
        val between = generateSequence(into) { it.parent() }.takeWhile { it !== item }
        return item.takeIf {
            between.none {
                generateSequence(it.previousSibling(), Node::previousSibling).any(::shows)
            }
        }
    }

    /** Whether [node] shows: not if it's blank, or an empty span, as an id is kept on. */
    private fun shows(node: Node): Boolean =
        when (node) {
            is TextNode -> !node.isBlank
            is Element ->
                node.normalName() != "span" || node.childNodeSize() > 0 || node.hasClass(TASK)
            else -> false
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
     * What the element [name] of [markup] is kept as in [into], as [Markup.element] says, but a
     * link in a drawing's words, which is a span of them, as a group can't be in words; null if it
     * isn't.
     */
    private fun keptAs(markup: Markup, name: String, into: Element): String? =
        if (
            markup === Markup.SVG &&
                name.equals("a", ignoreCase = true) &&
                into.normalName() in WORDS
        ) {
            "tspan"
        } else {
            markup.element(name)
        }

    /**
     * Copies [from]'s attributes that [markup] keeps to [to], named as it writes them: a direction
     * or a language only if a browser reads it as one; a style, or any other of a drawing's, as XML
     * will read it, unless it would fetch something read that way. `xml:lang` stands in for a
     * missing `lang`.
     */
    private fun attributes(from: Element, markup: Markup, to: Element) {
        for (attribute in from.attributes()) {
            // A drawing's paths can be long: checking a thousand elements' could take a while.
            checked += attribute.value.length
            if (checked >= TICK_CHARS) {
                checked = 0
                tick()
            }
            val name = markup.attribute(attribute.key) ?: continue
            val value =
                when {
                    name == "dir" -> directionOf(attribute.value)
                    name == "lang" -> languageTagOf(attribute.value)
                    name == "style" || markup === Markup.SVG ->
                        DocumentStyles.inAttribute(attribute.value, ::tick)
                    else -> attribute.value
                }
            if (value != null) to.attributes().put(name, value)
        }
        val language = languageTagOf(from.attr("xml:lang"))
        if (!to.hasAttr("lang") && language != null) to.attributes().put("lang", language)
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
        if (a.isBackLink()) backLink(a, copy)
    }

    /**
     * A footnote's [copy] of its link [back] to where it's cited, its ↩ an ↑, which no font draws
     * as an emoji, as Android's do the ↩, keeping the words [back] says it in, if it does.
     */
    private fun backLink(back: Element, copy: Element) {
        val label = back.attr("aria-label").trim()
        if (label.isNotEmpty()) copy.attributes().put("aria-label", label)
        for (text in copy.allElements.flatMap { it.textNodes() }) {
            text.text(RETURN.replace(text.wholeText, UP))
        }
    }

    /**
     * Whether this link leads from a footnote back to where it's cited, as commonmark, GitHub,
     * Pandoc, kramdown and others mark one.
     */
    private fun Element.isBackLink(): Boolean =
        hasAttr("data-footnote-backref") ||
            attr("role").trim().equals("doc-backlink", ignoreCase = true) ||
            classNames().any { it in BACK_LINKS }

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
        val shown = if (isRasterData(src)) src else found?.nameOf(src)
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
        /** The parts of a drawing that can point at another part of it. */
        val POINTING = setOf("use", "textPath", "linearGradient", "radialGradient", "pattern")

        /** The parts of a drawing that are words, as their tags read in lower case. */
        val WORDS = setOf("text", "tspan", "textpath")

        /** The classes of a footnote's link back, as tools that write footnotes give it. */
        val BACK_LINKS = setOf("footnote-backref", "footnote-back", "reversefootnote")

        /** A ↩, which Android's fonts draw as an emoji, as it is or asked for as text or emoji. */
        val RETURN = Regex("""↩[\x{FE0E}\x{FE0F}]?""")
        const val UP = "↑"
    }
}

/**
 * The pictures a document shows from its own [folder], or a folder in it, packed into the book as
 * they're met: those of a kind [pictureTypeOf] tells as they are, read again as the book is packed,
 * so they needn't all be in memory at once; and SVG drawings as [drawingOf] copies them, once, kept
 * until then, up to [MAX_KEPT_DRAWING_BYTES] of them. A document's pictures from anywhere else, as
 * on the web, can't come into the book. Reading a drawing tells [tick] as it goes.
 */
private class DocumentPictures(folder: File, private val tick: () -> Unit) {
    private val root = folder.canonicalFile
    private val names = mutableMapOf<File, String?>()
    val packed = mutableListOf<Resource>()

    /** How many bytes the drawings kept for packing come to. */
    private var kept = 0L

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

    /**
     * Packs [picture], if it's one a book shows, telling what it is from its first bytes, and its
     * name in the book; or null if it's none, or too big, or can't be read.
     */
    private fun pack(picture: File): String? {
        val resource =
            try {
                resourceOf(picture)
            } catch (_: IOException) {
                null
            }
        return resource?.let { (type, read) ->
            "images/picture-${packed.size + 1}.${extensionOf(type)}"
                .also {
                    packed += Resource(it, type, read)
                }
        }
    }

    /** What kind of picture [picture] is, and how its bytes are read as it's packed. */
    private fun resourceOf(picture: File): Pair<String, () -> ByteArray>? {
        if (picture.length() > MAX_ENTRY_BYTES) return null
        val head = picture.inputStream().use { it.readUpTo(HEAD) }
        val type = pictureTypeOf(head)
        if (type != null) {
            return type to
                {
                    bytesIn(picture) ?: throw IOException("${picture.name} is too big now")
                }
        }
        if (!picture.extension.equals("svg", ignoreCase = true)) return null
        // Written no bigger than what's left, a drawing past the budget isn't made in full only
        // to be left out.
        val left = minOf(MAX_KEPT_DRAWING_BYTES - kept, MAX_ENTRY_BYTES.toLong()).toInt()
        if (left <= 0) return null
        val drawing =
            bytesIn(picture)?.let { drawingOf(PlainText.htmlTextOf(it), left, tick) } ?: return null
        kept += drawing.size
        return DRAWING to { drawing }
    }

    /** [picture]'s bytes, or null if there are more than a book's file can hold. */
    private fun bytesIn(picture: File): ByteArray? =
        picture
            .inputStream()
            .use { it.readUpTo(MAX_ENTRY_BYTES + 1, picture.length()) }
            .takeIf { it.size <= MAX_ENTRY_BYTES }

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
    }
}

/**
 * The drawing an SVG file's [text] holds, as a book can take it: parsed as a page is, but with no
 * more than [MAX_DRAWING_ELEMENTS] elements, and copied through the same allow-list as a page's
 * drawings, with the file's own styles, as far as [DocumentStyles] keeps them, but no pictures from
 * files, each sheet in a `<style>` of its own; then written as [writtenDrawing] writes it, in
 * [most] bytes at most. Null if it holds none, or can't be written so. Tells [tick] as it goes,
 * every step of the way, so Cancel holds even for a big one.
 */
private fun drawingOf(text: String, most: Int, tick: () -> Unit): ByteArray? {
    val file =
        try {
            DocumentConverter.pageOf(text, most = MAX_DRAWING_ELEMENTS) { tick() }
        } catch (_: ConvertException) {
            return null
        }
    val sheets = DocumentStyles.of(file, tick)
    // The drawing alone is copied, as a page's body is, so nothing else in the file comes with it.
    val svg = file.body().selectFirst("svg") ?: return null
    val copy = BodyCopy(null, "") { tick() }.of(Element("div").appendChild(svg))
    for (sheet in sheets.asReversed()) {
        val style =
            Element(Tag.valueOf("style", Markup.SVG.namespace, ParseSettings.preserveCase), "")
        copy.child(0).prependChild(style.appendChild(TextNode(sheet)))
    }
    return writtenDrawing(copy, most, tick)
}

/**
 * The drawing [copy] holds, written as UTF-8, if it's no more than [most] bytes, and XML a reader's
 * parser reads, as a page has to be, whose sheets, as that parser reads them, fetch nothing; else
 * null. Tells [tick] as it goes.
 */
private fun writtenDrawing(copy: Element, most: Int, tick: () -> Unit): ByteArray? {
    val written = BoundedText(most, tick)
    try {
        copy.html(written)
    } catch (_: BoundedText.Full) {
        return null
    }
    val drawing = Xhtml.withoutRefused(written.toString(), tick)
    // Its sheets are checked again as that parser reads them.
    val safe = Xhtml.sheetsIn(drawing, tick)?.none { DocumentStyles.fetches(it, tick) } == true
    return if (safe) drawing.toByteArray().takeIf { it.size <= most } else null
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

/**
 * [dir] as a direction XHTML takes, `ltr`, `rtl` or `auto`, whatever case it's written in, or null
 * if it's none of them, as a browser takes it.
 */
internal fun directionOf(dir: String): String? = DIRECTIONS.firstOrNull {
    it.equals(dir.trim(), ignoreCase = true)
}

/**
 * [lang] if it's written as a language tag, as `en`, `en-GB` or `zh-Hant-TW` are, of at most the 35
 * characters BCP 47 asks readers to take, or else null. One written with underscores, as Java
 * writes `en_GB`, is read with hyphens, as Readium has read them.
 */
internal fun languageTagOf(lang: String): String? =
    lang.trim().replace('_', '-').takeIf {
        it.length <= MAX_LANGUAGE_TAG && LANGUAGE_TAG.matches(it)
    }

/**
 * The most elements an SVG file's drawing can have, which is read whole as it's found, while the
 * document's page is in memory: a tenth of a page's ([MAX_ELEMENTS]), which takes 17 MB or so at
 * most. Maps and charts have a few thousand.
 */
internal const val MAX_DRAWING_ELEMENTS = 25_000

/**
 * The most bytes a document's drawings, kept from when they're read until the book is packed, can
 * come to; a drawing past them leaves its words. Two of the biggest a book's file can hold.
 */
internal const val MAX_KEPT_DRAWING_BYTES = 2L * MAX_ENTRY_BYTES

/** The class of an old page's centred block, which kendai's style centres. */
internal const val CENTRED = "kendai-centre"

/**
 * The classes of a task's box, which kendai's style draws, of a done task's, ticked, and of a list
 * item that starts with one, which shows it in place of a bullet.
 */
internal const val TASK = "kendai-task"
internal const val TASK_DONE = "kendai-task-done"
internal const val TASK_ITEM = "kendai-task-item"

private val OUTSIDE = Regex("^(https?|mailto):", RegexOption.IGNORE_CASE)
private val SCHEME = Regex("^[a-z][a-z0-9+.-]*:", RegexOption.IGNORE_CASE)
private val DIRECTIONS = listOf("ltr", "rtl", "auto")

/** How long a language tag can be, as BCP 47 asks every reader to take. */
private const val MAX_LANGUAGE_TAG = 35

/** A language tag's shape: a language, then subtags, as for a script, a region or a variant. */
private val LANGUAGE_TAG = Regex("[A-Za-z]{1,8}(?:-[A-Za-z0-9]{1,8})*")
