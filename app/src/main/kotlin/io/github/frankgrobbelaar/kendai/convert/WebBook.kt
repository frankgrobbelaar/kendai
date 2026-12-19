package io.github.frankgrobbelaar.kendai.convert

import java.io.File
import java.io.OutputStream
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A book written up as web pages: chapters of XHTML, their pictures and other files, the contents
 * and the details. A converter writes one from a format Readium doesn't read, and [pack] makes it
 * an EPUB 3, which the reader opens and which can be saved.
 */
internal class WebBook(
    val details: WebDetails,
    val chapters: List<Chapter>,
    val resources: List<Resource> = emptyList(),
    val contents: List<ContentsLine> = emptyList(),
    /** The cover, one of the [resources]. */
    val cover: Resource? = null,
    coverPage: Boolean = cover != null,
    /** The book's own styles, after kendai's few. */
    val style: String = "",
    /**
     * Style sheets of the book's own, each a file of its own ([sheetName]) that its chapters link
     * after kendai's ([stylesWith]), so none can run into the next.
     */
    val sheets: List<String> = emptyList(),
) {
    /**
     * Whether the cover gets a page of its own before the chapters: not if they show it already,
     * nor in a fixed-layout book, whose pages are as it made them. A page of kendai's there would
     * have no size for its pages to be shown at, and would move every page after it to the other
     * side of the spine.
     */
    val coverPage: Boolean = coverPage && !details.fixedLayout
}

/** What a book says about itself. */
internal class WebDetails(
    val title: String,
    val identifier: String,
    val language: String,
    val authors: List<String> = emptyList(),
    val series: String = "",
    val seriesIndex: Double? = null,
    val description: String = "",
    val publisher: String = "",
    val date: String = "",
    /** Whether its pages are laid out as they're drawn, as comics and picture books are. */
    val fixedLayout: Boolean = false,
    /** Whether its pages turn from right to left, as manga's do. */
    val rightToLeft: Boolean = false,
)

/**
 * A chapter: its file's name in the book, its title, and what goes in its `<body>`, as XHTML. Its
 * [head] is what goes in its `<head>` besides the title: kendai's few styles, unless the book
 * brings its own; [bodyAttributes] are its `<body>` tag's, as XHTML.
 */
internal class Chapter(
    val name: String,
    val title: String,
    val body: String,
    val head: String = KENDAI_STYLES,
    val bodyAttributes: String = "",
)

/**
 * A file in the book besides its chapters, at [name] (such as `images/cover.jpg`): a picture, a
 * font or styles. Its bytes are only [read] as it's packed, so a big book's pictures needn't all be
 * in memory at once.
 */
internal class Resource(val name: String, val mediaType: String, val read: () -> ByteArray) {
    constructor(
        name: String,
        mediaType: String,
        bytes: ByteArray,
    ) : this(name, mediaType, { bytes })
}

/** A line of the contents, pointing into a chapter, with the lines under it. */
internal class ContentsLine(
    val title: String,
    val href: String,
    val children: List<ContentsLine> = emptyList(),
)

/** What a chapter's head holds when its book brings no styles of its own: kendai's. */
internal const val KENDAI_STYLES = """<link rel="stylesheet" type="text/css" href="style.css"/>"""

/** A chapter's head that links kendai's style sheet and then [count] of the book's own. */
internal fun stylesWith(count: Int): String =
    KENDAI_STYLES +
        (0 until count).joinToString("") {
            """<link rel="stylesheet" type="text/css" href="${sheetName(it)}"/>"""
        }

/** The file the book's own style sheet numbered [index] from 0 is in. */
internal fun sheetName(index: Int): String = "style-${index + 1}.css"

/** Packs a [WebBook] as an EPUB 3, with an EPUB 2 table of contents for older readers. */
internal object EpubPacker {
    /**
     * Packs [book] into [to], telling [progress] how far it got, from 0 to 1, after each file, and
     * again as a big one is packed.
     */
    fun pack(
        book: WebBook,
        to: File,
        modified: Instant = Instant.now(),
        progress: (Float) -> Unit = {},
    ) {
        to.outputStream().buffered().use { pack(book, it, modified, progress) }
    }

    fun pack(
        book: WebBook,
        to: OutputStream,
        modified: Instant = Instant.now(),
        progress: (Float) -> Unit = {},
    ) {
        val files = (book.chapters.size + book.resources.size).coerceAtLeast(1)
        var packed = 0
        // Told again as a big file is packed, a step at a time, so Cancel holds.
        val again = { progress(packed.toFloat() / files) }
        val next = {
            packed++
            again()
        }
        ZipOutputStream(to).use { zip ->
            // The mimetype comes first and uncompressed, so a reader can tell what the file is.
            zip.stored(MIMETYPE, "application/epub+zip".toByteArray())
            zip.deflated("META-INF/container.xml", CONTAINER, again)
            zip.deflated("$ROOT/content.opf", packageDocument(book, modified), again)
            zip.deflated("$ROOT/nav.xhtml", navigation(book), again)
            zip.deflated("$ROOT/toc.ncx", ncx(book), again)
            zip.deflated("$ROOT/style.css", STYLE + book.style, again)
            book.sheets.forEachIndexed { i, sheet ->
                zip.deflated("$ROOT/${sheetName(i)}", sheet, again)
            }
            if (book.cover != null && book.coverPage) {
                zip.deflated("$ROOT/$COVER_PAGE", coverPage(book.cover, book.details), again)
            }
            for (chapter in book.chapters) {
                zip.deflated("$ROOT/${chapter.name}", page(chapter, book.details), again)
                next()
            }
            for (resource in book.resources) {
                val bytes = resource.read()
                // Pictures are compressed already; fonts and styles shrink.
                if (
                    resource.mediaType.startsWith("image/") && !resource.mediaType.contains("svg")
                ) {
                    zip.stored("$ROOT/${resource.name}", bytes)
                } else {
                    zip.deflated("$ROOT/${resource.name}", bytes, again)
                }
                next()
            }
        }
    }

    private fun packageDocument(book: WebBook, modified: Instant): String {
        val direction =
            if (book.details.rightToLeft) """ page-progression-direction="rtl"""" else ""
        return """<?xml version="1.0" encoding="utf-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id" xml:lang="${escape(book.details.language)}">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
${metadata(book, modified)}</metadata>
<manifest>
${manifest(book)}</manifest>
<spine toc="ncx"$direction>
${spine(book)}</spine>
</package>
"""
    }

    private fun metadata(book: WebBook, modified: Instant): String = buildString {
        val details = book.details
        appendLine("""<dc:identifier id="id">${escape(details.identifier)}</dc:identifier>""")
        appendLine("<dc:title>${escape(details.title)}</dc:title>")
        details.authors.forEach { appendLine("<dc:creator>${escape(it)}</dc:creator>") }
        appendLine("<dc:language>${escape(details.language)}</dc:language>")
        if (details.description.isNotBlank()) {
            appendLine("<dc:description>${escape(details.description)}</dc:description>")
        }
        if (details.publisher.isNotBlank()) {
            appendLine("<dc:publisher>${escape(details.publisher)}</dc:publisher>")
        }
        if (details.date.isNotBlank()) appendLine("<dc:date>${escape(details.date)}</dc:date>")
        val stamp = modified.truncatedTo(ChronoUnit.SECONDS)
        appendLine("""<meta property="dcterms:modified">$stamp</meta>""")
        if (details.fixedLayout) {
            appendLine("""<meta property="rendition:layout">pre-paginated</meta>""")
        }
        if (details.series.isNotBlank()) series(details.series, details.seriesIndex)
        if (book.cover != null) appendLine("""<meta name="cover" content="$COVER_ID"/>""")
    }

    /** The series, as EPUB 3 has it and, for older readers, as Calibre writes it. */
    private fun StringBuilder.series(name: String, index: Double?) {
        appendLine("""<meta property="belongs-to-collection" id="series">${escape(name)}</meta>""")
        appendLine("""<meta refines="#series" property="collection-type">series</meta>""")
        if (index != null) {
            appendLine(
                """<meta refines="#series" property="group-position">${number(index)}</meta>"""
            )
        }
        appendLine("""<meta name="calibre:series" content="${escape(name)}"/>""")
        if (index != null) {
            appendLine("""<meta name="calibre:series_index" content="${number(index)}"/>""")
        }
    }

    private fun manifest(book: WebBook): String = buildString {
        item("nav", "nav.xhtml", XHTML, properties = "nav")
        item("ncx", "toc.ncx", "application/x-dtbncx+xml")
        item("style", "style.css", "text/css")
        book.sheets.indices.forEach { item("style-${it + 1}", sheetName(it), "text/css") }
        if (book.cover != null && book.coverPage) item("cover-page", COVER_PAGE, XHTML)
        book.chapters.forEachIndexed { i, chapter ->
            item("chapter-${i + 1}", chapter.name, XHTML, properties = chapter.properties)
        }
        book.resources.forEachIndexed { i, resource ->
            if (resource === book.cover) {
                item(COVER_ID, resource.name, resource.mediaType, properties = "cover-image")
            } else {
                item("resource-${i + 1}", resource.name, resource.mediaType)
            }
        }
    }

    /** What EPUB asks a chapter to say about itself: whether it holds MathML, or draws SVG. */
    private val Chapter.properties: String?
        get() =
            listOfNotNull("mathml".takeIf { "<math" in body }, "svg".takeIf { "<svg" in body })
                .joinToString(" ")
                .ifEmpty { null }

    private fun StringBuilder.item(
        id: String,
        href: String,
        mediaType: String,
        properties: String? = null,
    ) {
        val more = properties?.let { """ properties="$it"""" }.orEmpty()
        appendLine(
            """<item id="$id" href="${escape(href)}" media-type="${escape(mediaType)}"$more/>"""
        )
    }

    private fun spine(book: WebBook): String = buildString {
        if (book.cover != null && book.coverPage) appendLine("""<itemref idref="cover-page"/>""")
        book.chapters.indices.forEach { appendLine("""<itemref idref="chapter-${it + 1}"/>""") }
    }

    private fun navigation(book: WebBook): String {
        fun lines(lines: List<ContentsLine>): String =
            lines.joinToString("", "<ol>", "</ol>") { line ->
                val under = if (line.children.isEmpty()) "" else lines(line.children)
                """<li><a href="${escape(line.href)}">${escape(line.title)}</a>$under</li>"""
            }
        val contents =
            book.contents.ifEmpty {
                book.chapters.map { ContentsLine(it.title, it.name) }
            }
        val body =
            """<nav epub:type="toc" id="toc"><h1>${escape(book.details.title)}</h1>${lines(contents)}</nav>"""
        return page(Chapter(NAV, book.details.title, body), book.details)
    }

    private fun ncx(book: WebBook): String {
        var order = 0
        fun points(lines: List<ContentsLine>): String =
            lines.joinToString("") { line ->
                order++
                """<navPoint id="point-$order" playOrder="$order"><navLabel><text>${escape(line.title)}</text></navLabel><content src="${escape(line.href)}"/>${points(line.children)}</navPoint>"""
            }
        val contents =
            book.contents.ifEmpty {
                book.chapters.map { ContentsLine(it.title, it.name) }
            }
        return """<?xml version="1.0" encoding="utf-8"?>
<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
<head><meta name="dtb:uid" content="${escape(book.details.identifier)}"/></head>
<docTitle><text>${escape(book.details.title)}</text></docTitle>
<navMap>${points(contents)}</navMap>
</ncx>
"""
    }

    private fun coverPage(cover: Resource, details: WebDetails): String =
        page(
            Chapter(
                COVER_PAGE,
                details.title,
                """<div class="cover"><img src="${escape(cover.name)}" alt="${escape(details.title)}"/></div>""",
            ),
            details,
        )

    /** A chapter's page: XHTML around its body, with its head. */
    private fun page(chapter: Chapter, details: WebDetails): String {
        val language = escape(details.language)
        val attributes = if (chapter.bodyAttributes.isBlank()) "" else " ${chapter.bodyAttributes}"
        return """<?xml version="1.0" encoding="utf-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" lang="$language" xml:lang="$language">
<head>
<meta charset="utf-8"/>
<title>${escape(chapter.title)}</title>
${chapter.head}
</head>
<body$attributes>
${chapter.body}
</body>
</html>
"""
    }

    private fun ZipOutputStream.deflated(name: String, text: String, tick: () -> Unit) {
        deflated(name, text.toByteArray(), tick)
    }

    /** Packs [bytes] as [name], compressed a [CHUNK] at a time, telling [tick] after each. */
    private fun ZipOutputStream.deflated(name: String, bytes: ByteArray, tick: () -> Unit) {
        putNextEntry(ZipEntry(name))
        for (start in bytes.indices step CHUNK) {
            write(bytes, start, minOf(CHUNK, bytes.size - start))
            tick()
        }
        closeEntry()
    }

    private fun ZipOutputStream.stored(name: String, bytes: ByteArray) {
        val entry =
            ZipEntry(name).apply {
                method = ZipEntry.STORED
                size = bytes.size.toLong()
                compressedSize = bytes.size.toLong()
                crc = CRC32().apply { update(bytes) }.value
            }
        putNextEntry(entry)
        write(bytes)
        closeEntry()
    }

    /** 3 for 3.0, and 2.5 as it is. */
    private fun number(value: Double): String =
        if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()

    /** How much of a file is compressed between reports of how far packing has got. */
    private const val CHUNK = 1024 * 1024

    private const val MIMETYPE = "mimetype"
    private const val ROOT = "OEBPS"
    private const val NAV = "nav.xhtml"
    private const val COVER_PAGE = "cover.xhtml"
    private const val COVER_ID = "cover-image"
    private const val XHTML = "application/xhtml+xml"

    private const val CONTAINER =
        """<?xml version="1.0" encoding="utf-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
<rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>
"""

    /**
     * Only what a converted book needs to look like a book; the reader's own settings do the rest.
     */
    private const val STYLE =
        """img { max-width: 100%; }
.cover { text-align: center; height: 100%; }
.cover img { max-height: 100%; }
.image { text-align: center; margin: 1em 0; }
.title, .subtitle { text-align: center; }
.epigraph { margin: 1em 0 1em 25%; font-style: italic; }
.text-author { text-align: right; font-style: italic; }
.poem { margin: 1em 2em; }
.stanza { margin: 1em 0; }
.verse { margin: 0; text-indent: 0; }
.cite { margin: 1em 2em; }
.empty-line { margin: 0; }
.note { vertical-align: super; font-size: 0.75em; line-height: 0; }
table { border-collapse: collapse; margin: 1em 0; }
td { padding: 0.15em 1em 0.15em 0; vertical-align: top; text-align: left; }
"""
}

/** [text] made safe to put in XML, as text or in an attribute. */
internal fun escape(text: String): String =
    buildString(text.length) {
        for (c in text) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                else -> if (c.isAllowedInXml()) append(c)
            }
        }
    }

/** XML 1.0 refuses most control characters, which old books sometimes hold, and two others. */
internal fun Char.isAllowedInXml(): Boolean =
    if (this < ' ') this == '\t' || this == '\n' || this == '\r' else this !in NOT_CHARACTERS

/**
 * Whether XML holds the character [code]: one of Unicode's, not half of a letter outside its first
 * plane on its own, and not one XML refuses.
 */
internal fun isAllowedInXml(code: Int): Boolean =
    Character.isValidCodePoint(code) &&
        code !in Char.MIN_SURROGATE.code..Char.MAX_SURROGATE.code &&
        (code > Char.MAX_VALUE.code || code.toChar().isAllowedInXml())

/** The two code points Unicode keeps for "not a character". */
private const val NOT_CHARACTERS = "\uFFFE\uFFFF"
