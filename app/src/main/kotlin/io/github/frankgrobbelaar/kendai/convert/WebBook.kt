package io.github.frankgrobbelaar.kendai.convert

import java.io.File
import java.io.OutputStream
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A book written up as web pages: chapters of XHTML, their pictures, the contents and the details.
 * A converter writes one from a format Readium doesn't read, and [pack] makes it an EPUB 3, which
 * the reader opens and which can be saved.
 */
internal class WebBook(
    val details: WebDetails,
    val chapters: List<Chapter>,
    val pictures: List<Picture> = emptyList(),
    val contents: List<ContentsLine> = emptyList(),
    /** The cover, one of the [pictures]. */
    val cover: Picture? = null,
    /** The book's own styles, after kendai's few. */
    val style: String = "",
)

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
)

/** A chapter: its file's name in the book, its title, and what goes in its `<body>`, as XHTML. */
internal class Chapter(val name: String, val title: String, val body: String)

/** A picture in the book, at [name] (such as `images/cover.jpg`). */
internal class Picture(val name: String, val mediaType: String, val bytes: ByteArray)

/** A line of the contents, pointing into a chapter, with the lines under it. */
internal class ContentsLine(
    val title: String,
    val href: String,
    val children: List<ContentsLine> = emptyList(),
)

/** Packs a [WebBook] as an EPUB 3, with an EPUB 2 table of contents for older readers. */
internal object EpubPacker {
    /** Packs [book] into [to], telling [progress] how far it got, from 0 to 1, after each file. */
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
        val files = (book.chapters.size + book.pictures.size).coerceAtLeast(1)
        var packed = 0
        val next = {
            packed++
            progress(packed.toFloat() / files)
        }
        ZipOutputStream(to).use { zip ->
            // The mimetype comes first and uncompressed, so a reader can tell what the file is.
            zip.stored(MIMETYPE, "application/epub+zip".toByteArray())
            zip.deflated("META-INF/container.xml", CONTAINER)
            zip.deflated("$ROOT/content.opf", packageDocument(book, modified))
            zip.deflated("$ROOT/nav.xhtml", navigation(book))
            zip.deflated("$ROOT/toc.ncx", ncx(book))
            zip.deflated("$ROOT/style.css", STYLE + book.style)
            if (book.cover != null) {
                zip.deflated("$ROOT/$COVER_PAGE", coverPage(book.cover, book.details))
            }
            for (chapter in book.chapters) {
                zip.deflated(
                    "$ROOT/${chapter.name}",
                    page(chapter.title, book.details, chapter.body),
                )
                next()
            }
            for (picture in book.pictures) {
                zip.stored("$ROOT/${picture.name}", picture.bytes)
                next()
            }
        }
    }

    private fun packageDocument(book: WebBook, modified: Instant): String =
        """<?xml version="1.0" encoding="utf-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id" xml:lang="${escape(book.details.language)}">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
${metadata(book, modified)}</metadata>
<manifest>
${manifest(book)}</manifest>
<spine toc="ncx">
${spine(book)}</spine>
</package>
"""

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
        if (book.cover != null) item("cover-page", COVER_PAGE, XHTML)
        book.chapters.forEachIndexed { i, chapter -> item("chapter-${i + 1}", chapter.name, XHTML) }
        book.pictures.forEachIndexed { i, picture ->
            if (picture === book.cover) {
                item(COVER_ID, picture.name, picture.mediaType, properties = "cover-image")
            } else {
                item("picture-${i + 1}", picture.name, picture.mediaType)
            }
        }
    }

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
        if (book.cover != null) appendLine("""<itemref idref="cover-page"/>""")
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
        return page(book.details.title, book.details, body)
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

    private fun coverPage(cover: Picture, details: WebDetails): String =
        page(
            details.title,
            details,
            """<div class="cover"><img src="${escape(cover.name)}" alt="${escape(details.title)}"/></div>""",
        )

    /** A chapter's page: XHTML around its body, with the book's styles. */
    private fun page(title: String, details: WebDetails, body: String): String {
        val language = escape(details.language)
        return """<?xml version="1.0" encoding="utf-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" lang="$language" xml:lang="$language">
<head>
<meta charset="utf-8"/>
<title>${escape(title)}</title>
<link rel="stylesheet" type="text/css" href="style.css"/>
</head>
<body>
$body
</body>
</html>
"""
    }

    private fun ZipOutputStream.deflated(name: String, text: String) {
        putNextEntry(ZipEntry(name))
        write(text.toByteArray())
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

    private const val MIMETYPE = "mimetype"
    private const val ROOT = "OEBPS"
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
private fun Char.isAllowedInXml(): Boolean =
    if (this < ' ') this == '\t' || this == '\n' || this == '\r' else this !in NOT_CHARACTERS

/** The two code points Unicode keeps for "not a character". */
private const val NOT_CHARACTERS = "\uFFFE\uFFFF"
