package io.github.frankgrobbelaar.kendai.convert

import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** EPUBs made for the tests that turn them into MOBIs: as small as a book can be. */
internal object EpubSamples {
    /**
     * A chapter's [file] in the book, what goes in its `<body>`, and what more in its `<head>`; or,
     * if it has [html], that whole page as it's written, an HTML page rather than XHTML.
     */
    class Page(val file: String, val body: String, val head: String = "", val html: String? = null)

    /**
     * Writes an EPUB to [to]: [chapters] in reading order, [pictures] by their names under
     * `images/`, the [cover] picture named among them, the lines of [contents] for its navigation
     * document (`<li>` elements, none for no navigation), more [metadata] for its package document,
     * [spine] attributes and other [files] by their paths.
     */
    fun write(
        to: File,
        chapters: List<Page>,
        pictures: Map<String, ByteArray> = emptyMap(),
        cover: String? = null,
        contents: String? = null,
        metadata: String = "",
        spine: String = "",
        files: Map<String, ByteArray> = emptyMap(),
        title: String = "A Tale",
    ): File {
        ZipOutputStream(to.outputStream()).use { zip ->
            fun add(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            add("mimetype", "application/epub+zip".toByteArray())
            add("META-INF/container.xml", CONTAINER.toByteArray())
            add(
                "OEBPS/content.opf",
                opf(chapters, pictures, cover, contents, metadata, spine, title).toByteArray(),
            )
            chapters.forEach { add("OEBPS/${it.file}", page(it).toByteArray()) }
            pictures.forEach { (name, bytes) -> add("OEBPS/images/$name", bytes) }
            if (contents != null) add("OEBPS/nav.xhtml", navigation(contents).toByteArray())
            files.forEach { (name, bytes) -> add(name, bytes) }
        }
        return to
    }

    private fun opf(
        chapters: List<Page>,
        pictures: Map<String, ByteArray>,
        cover: String?,
        contents: String?,
        metadata: String,
        spine: String,
        title: String,
    ): String {
        val items =
            chapters.mapIndexed { i, chapter ->
                val type = if (chapter.html == null) "application/xhtml+xml" else "text/html"
                """<item id="c$i" href="${chapter.file}" media-type="$type"/>"""
            } +
                pictures.keys.mapIndexed { i, name ->
                    val type = if (name.endsWith(".png")) "image/png" else "image/jpeg"
                    """<item id="p$i" href="images/$name" media-type="$type"/>"""
                } +
                listOfNotNull(
                    contents?.let {
                        """<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>"""
                    }
                )
        val coverMeta =
            cover
                ?.let { """<meta name="cover" content="p${pictures.keys.indexOf(it)}"/>""" }
                .orEmpty()
        val itemrefs = chapters.indices.joinToString("") { """<itemref idref="c$it"/>""" }
        return """<?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
            <metadata xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:opf="http://www.idpf.org/2007/opf">
            <dc:identifier id="id">urn:uuid:1</dc:identifier>
            <dc:title>$title</dc:title>
            <dc:creator opf:role="aut">Ada Lovelace</dc:creator>
            <dc:language>en</dc:language>
            $coverMeta$metadata
            </metadata>
            <manifest>${items.joinToString("")}</manifest>
            <spine $spine>$itemrefs</spine>
            </package>"""
    }

    private fun page(page: Page) =
        page.html
            ?: """<?xml version="1.0" encoding="UTF-8"?>
            <html xmlns="http://www.w3.org/1999/xhtml"><head><title>x</title>${page.head}</head><body>${page.body}</body></html>"""

    private fun navigation(contents: String) =
        """<?xml version="1.0" encoding="UTF-8"?>
            <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>Contents</title></head>
            <body><nav epub:type="toc"><ol>$contents</ol></nav></body></html>"""

    /** A small JPEG of one colour, which is [color]'s; each is a different picture. */
    fun jpeg(color: Int, size: Int = 16): ByteArray =
        picture(color, size, Bitmap.CompressFormat.JPEG)

    /** [jpeg] with an EXIF segment after its start saying its [orientation]. */
    fun oriented(jpeg: ByteArray, orientation: Int): ByteArray {
        val exif =
            "Exif\u0000\u0000MM".toByteArray(Charsets.ISO_8859_1) +
                byteArrayOf(0, 0x2A, 0, 0, 0, 8, 0, 1, 0x01, 0x12, 0, 3, 0, 0, 0, 1) +
                byteArrayOf(0, orientation.toByte(), 0, 0, 0, 0, 0, 0)
        val segment = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0, (exif.size + 2).toByte()) + exif
        return jpeg.copyOf(2) + segment + jpeg.copyOfRange(2, jpeg.size)
    }

    /** A small PNG of one colour. */
    fun png(color: Int, size: Int = 16): ByteArray = picture(color, size, Bitmap.CompressFormat.PNG)

    private fun picture(color: Int, size: Int, format: Bitmap.CompressFormat): ByteArray {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        return ByteArrayOutputStream().also { bitmap.compress(format, 90, it) }.toByteArray()
    }

    /** A JPEG of noise [size] pixels square, which no JPEG can make small. */
    fun noise(size: Int): ByteArray {
        val random = Random(1)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(
            IntArray(size * size) {
                Color.rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256))
            },
            0,
            size,
            0,
            0,
            size,
            size,
        )
        return ByteArrayOutputStream()
            .also { bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it) }
            .toByteArray()
    }

    private const val CONTAINER =
        """<?xml version="1.0"?>
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
            <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
            </container>"""
}
