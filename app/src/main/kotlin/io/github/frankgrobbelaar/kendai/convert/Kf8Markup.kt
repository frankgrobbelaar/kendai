package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.Epub
import io.github.frankgrobbelaar.kendai.library.local
import org.jsoup.Jsoup
import org.jsoup.nodes.Comment
import org.jsoup.nodes.DataNode
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Entities
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.nodes.XmlDeclaration
import org.jsoup.parser.ParseSettings
import org.jsoup.parser.Parser
import org.jsoup.select.NodeFilter

/**
 * An EPUB's chapters as a KF8 book holds them ([Kf8Text]): each a file, cut into its skeleton, the
 * head and the frame of its body, and fragments of about [FRAGMENT] bytes of what the body holds,
 * which a Kindle puts back in place. Pictures and fonts become resources ([MobiImages]), style
 * sheets and SVG pictures flows of their own ([Kf8Flows]), and links to them `kindle:` addresses
 * ([Kf8Address]), as links to places in the book are once every place is known. Each element of a
 * body gets the `aid` attribute real books give it, which is how a fragment names its place.
 */
internal class Kf8Markup(
    private val epub: EpubSource,
    resources: MobiImages,
    private val progress: (Float) -> Unit = {},
) {
    private val chapters = epub.chapters.withIndex().associate { (i, path) -> path to i }
    private val flows = Kf8Flows(epub, resources)

    /** The places links can point at, numbered as their marks are, by chapter and id. */
    private val anchors = mutableMapOf<String, Int>()

    /** The places links point at, numbered as the links' placeholders are. */
    private val targets = mutableListOf<Kf8Target>()
    private var aids = 0

    /** The book's text, with its links and contents. */
    fun write(): Kf8Text {
        val files =
            epub.chapters.mapIndexedNotNull { i, path ->
                progress(i.toFloat() / epub.chapters.size)
                file(i, path)
            }
        return Kf8Text(files, targets, anchors, flows.all, contentsOf(files))
    }

    /** The chapter at [path], numbered [chapter], as a file; null if it's missing. */
    private fun file(chapter: Int, path: String): Kf8File? {
        val document = pageOf(epub.bytesOf(path) ?: return null)
        val body = checkNotNull(document.selectFirst("body"))
        val head = document.selectFirst("head") ?: Element("head").also { body.before(it) }
        document.select("script").remove()
        styles(document, head, path)
        body.select("img[src]").forEach { picture(it, "src", path) }
        body.select("image").forEach { image ->
            image
                .attributes()
                .map { it.key }
                .filter { local(it) == "href" }
                .forEach {
                    picture(image, it, path)
                }
        }
        body.select("a[href]").forEach { link(it, path) }
        body.select("[style]").forEach { it.attr("style", flows.css(it.attr("style"), path)) }
        val heading = body.selectFirst("h1, h2, h3")?.text()?.trim()?.ifEmpty { null }
        val container = containerOf(body)
        giveAids(body)
        markPlaces(body, chapter)
        val fragments = fragmentsOf(container.childNodes())
        container.empty().appendChild(TextNode(MobiOffsets.anchor(INSERT)))
        val (before, after) =
            (XML_DECLARATION + document.outerHtml()).split(MobiOffsets.anchor(INSERT), limit = 2)
        return Kf8File(chapter, before, after, fragments, container.attr(AID), heading)
    }

    /**
     * The page [bytes] hold, read as XML if it's XHTML a reader can read, else as a browser reads
     * HTML, as kendai's own KF8 reader does ([Xhtml.asHtml]): a page can be HTML, or XHTML with a
     * mistake in it, where XML would take the words after a `<br>` to be in the `<br>`. It's
     * written as XHTML, without its XML declaration, which the file gets again.
     */
    private fun pageOf(bytes: ByteArray): Document {
        // A book never means the characters the marks are made of.
        val text = MobiOffsets.withoutMarks(textOf(bytes))
        val xml =
            Jsoup.parse(text, "", Parser.xmlParser()).takeIf {
                it.selectFirst("body") != null && Xhtml.isXml(text)
            }
        val page = xml ?: Jsoup.parse(Xhtml.asHtml(text), "", Parser.htmlParser().settings(HTML))
        page
            .outputSettings()
            .prettyPrint(false)
            .syntax(Document.OutputSettings.Syntax.xml)
            .escapeMode(Entities.EscapeMode.xhtml)
            .charset(Charsets.UTF_8)
        page
            .childNodes()
            .filter { it is XmlDeclaration || it is Comment && it.isXmlDeclaration }
            .forEach(Node::remove)
        page.selectFirst("html")?.takeIf { !it.hasAttr("xmlns") }?.attr("xmlns", XHTML)
        withoutMarks(page)
        return page
    }

    /** Takes the marks' characters out of [page]'s words, which character references can make. */
    private fun withoutMarks(page: Document) {
        page.traverse { node, _ ->
            when (node) {
                is TextNode -> node.text(MobiOffsets.withoutMarks(node.wholeText))
                is DataNode -> node.setWholeData(MobiOffsets.withoutMarks(node.wholeData))
                is Element ->
                    node.attributes().forEach { it.setValue(MobiOffsets.withoutMarks(it.value)) }
            }
        }
    }

    /**
     * [document]'s style sheets as flows: each linked sheet's link made an address, and each of its
     * own `<style>` blocks a flow linked from the [head] where it was. Other links go, as a Kindle
     * has nothing to follow them to.
     */
    private fun styles(document: Document, head: Element, path: String) {
        for (link in head.select("link")) {
            val sheet = link.attr("rel").split(' ').any { it.equals("stylesheet", true) }
            val address =
                flows.targetOf(link.attr("href"), path)?.takeIf { sheet }?.let(flows::styleSheet)
            if (address == null) link.remove() else link.attr("href", address)
        }
        for (style in document.select("style")) {
            val link =
                Element("link")
                    .attr("rel", "stylesheet")
                    .attr("type", "text/css")
                    // HTML holds a style sheet as data, XML as text.
                    .attr("href", flows.styles(style.wholeText().ifEmpty { style.data() }, path))
            if (style.parent() == head) style.replaceWith(link)
            else {
                head.appendChild(link)
                style.remove()
            }
        }
    }

    /**
     * [element]'s picture, in its [attribute], as a resource's address, or an SVG picture's flow; a
     * picture that's missing, or can't be shown, goes, its page shown without it.
     */
    private fun picture(element: Element, attribute: String, path: String) {
        val target = flows.targetOf(element.attr(attribute), path) ?: return
        val svg = target.endsWith(".svg", ignoreCase = true) && element.normalName() == "img"
        val address = if (svg) flows.svg(target) else flows.pictureOf(target)
        if (address != null) element.attr(attribute, address) else element.remove()
    }

    /**
     * [link] to a place in the book as a placeholder its address takes the place of once every
     * place is known; to anything else in the book, only its text, as a Kindle can't open it.
     */
    private fun link(link: Element, path: String) {
        val href = link.attr("href").trim()
        if (href.isEmpty() || EXTERNAL.containsMatchIn(href)) return
        val file = href.substringBefore('#')
        val chapter = chapters[if (file.isEmpty()) path else Epub.resolve(path, file)]
        if (chapter == null) {
            link.removeAttr("href")
            return
        }
        targets += Kf8Target(chapter, Epub.percentDecoded(href.substringAfter('#', "")))
        link.attr("href", Kf8Text.placeholder(targets.lastIndex))
    }

    /**
     * Where a body's fragments go: the body, or the one element it holds, as a chapter's `<div>`
     * often is, and so on in.
     */
    private fun containerOf(body: Element): Element {
        var container = body
        while (true) {
            val only = container.children().singleOrNull()
            if (only == null || only.normalName() !in WRAPPERS) return container
            if (container.textNodes().any { !it.isBlank }) return container
            container = only
        }
    }

    /** Gives [body] and each element in it an `aid`, but those that hold nothing, and SVG's. */
    private fun giveAids(body: Element) {
        body.filter { node, _ ->
            when {
                node !is Element -> NodeFilter.FilterResult.CONTINUE
                node.normalName() in FOREIGN -> NodeFilter.FilterResult.SKIP_ENTIRELY
                else -> {
                    if (node.normalName() !in EMPTY) node.attr(AID, Kf8Address.base32(aids++))
                    NodeFilter.FilterResult.CONTINUE
                }
            }
        }
    }

    /** Marks each place in [body] a link can point at, before the element that's there. */
    private fun markPlaces(body: Element, chapter: Int) {
        for (element in body.select("[id], a[name]")) {
            val name = element.attr("name").takeIf { element.normalName() == "a" }
            for (id in listOfNotNull(element.id(), name).filter { it.isNotEmpty() }.distinct()) {
                val number = anchors.getOrPut(Kf8Text.key(chapter, id)) { anchors.size }
                element.before(TextNode(MobiOffsets.anchor(number.toString())))
            }
        }
    }

    /**
     * [nodes] written, in pieces of about [FRAGMENT] bytes, a place's mark in the same piece as the
     * element it's before; one piece, if there are no nodes.
     */
    private fun fragmentsOf(nodes: List<Node>): List<String> {
        val fragments = mutableListOf<StringBuilder>()
        val marks = StringBuilder()
        var size = 0
        for (node in nodes) {
            val html = node.outerHtml()
            if (node is TextNode && MobiOffsets.isAnchor(html)) {
                marks.append(html)
                continue
            }
            val bytes = html.toByteArray().size
            if (fragments.isEmpty() || size > 0 && size + bytes > FRAGMENT) {
                fragments += StringBuilder()
                size = 0
            }
            fragments.last().append(marks).append(html)
            marks.clear()
            size += bytes
        }
        if (fragments.isEmpty()) fragments += StringBuilder("\n")
        fragments.last().append(marks)
        return fragments.map { it.toString() }
    }

    /**
     * The lines of the contents: the book's own, for the chapters it has, else each chapter's first
     * heading.
     */
    private fun contentsOf(files: List<Kf8File>): List<Kf8Line> {
        val present = files.map { it.chapter }.toSet()
        return epub.contents
            .mapNotNull { entry ->
                chapters[entry.path]
                    ?.takeIf { it in present }
                    ?.let { Kf8Line(entry.title, entry.depth, Kf8Target(it, entry.fragment)) }
            }
            .ifEmpty {
                files.mapNotNull { file ->
                    file.heading?.let { Kf8Line(it, 0, Kf8Target(file.chapter, "")) }
                }
            }
    }

    /** [bytes] as text: UTF-16 if they start by saying so, else UTF-8, as an EPUB's pages are. */
    private fun textOf(bytes: ByteArray): String =
        when {
            bytes.startsWith(UTF_16_BIG) || bytes.startsWith(UTF_16_LITTLE) ->
                String(bytes, Charsets.UTF_16)
            bytes.startsWith(UTF_8_MARK) ->
                String(bytes, UTF_8_MARK.size, bytes.size - UTF_8_MARK.size, Charsets.UTF_8)
            else -> String(bytes, Charsets.UTF_8)
        }

    private fun ByteArray.startsWith(prefix: ByteArray) =
        size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

    private companion object {
        /** About how many bytes a fragment holds, as real books' do. */
        const val FRAGMENT = 8192
        const val AID = "aid"
        const val INSERT = "fragments"
        const val XML_DECLARATION = """<?xml version="1.0" encoding="UTF-8"?>""" + "\n"
        const val XHTML = "http://www.w3.org/1999/xhtml"

        /** HTML's tag names in lower case, as HTML's are; attributes as written, as SVG's need. */
        val HTML = ParseSettings(false, true)
        val EXTERNAL = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
        val WRAPPERS = setOf("div", "section", "article", "main")
        val FOREIGN = setOf("svg", "math")
        val EMPTY =
            setOf(
                "area",
                "base",
                "br",
                "col",
                "embed",
                "hr",
                "img",
                "input",
                "link",
                "meta",
                "param",
                "source",
                "track",
                "wbr",
            )
        val UTF_8_MARK = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val UTF_16_BIG = byteArrayOf(0xFE.toByte(), 0xFF.toByte())
        val UTF_16_LITTLE = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
    }
}
