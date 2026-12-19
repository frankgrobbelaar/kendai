package io.github.frankgrobbelaar.kendai.library

import java.io.File
import java.nio.charset.Charset
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Small books of each format, written into tests' temporary folders. */
object Samples {
    /** A one-pixel PNG: the smallest real picture, for covers. */
    val PNG: ByteArray =
        ("89504E470D0A1A0A0000000D4948445200000001000000010806000000" +
                "1F15C4890000000A49444154789C63000100000500010D0A2DB40000000049454E44AE426082")
            .chunked(2)
            .map { it.toInt(16).toByte() }
            .toByteArray()

    /**
     * An EPUB 3 with a title, an author, a series and a cover, and, if it's [locked], the licence a
     * book locked with Readium's own DRM, LCP, carries. A [fixed] one is laid out in fixed pages,
     * as a picture book is, read right to left if it's [rightToLeft]. Each of its [chapters] is the
     * body of a page of its own, in reading order: the first is text.xhtml, the next text2.xhtml,
     * or text.xml and text2.xml if that's their [extension]. Its [creators] are its author, unless
     * it's given others.
     */
    fun epub(
        file: File,
        title: String = "Moby-Dick",
        author: String = "Herman Melville",
        creators: String = "<dc:creator>$author</dc:creator>",
        cover: ByteArray? = PNG,
        locked: Boolean = false,
        fixed: Boolean = false,
        rightToLeft: Boolean = false,
        chapters: List<String> = listOf("<h1>Loomings</h1><p>Call me Ishmael.</p>"),
        extension: String = "xhtml",
        description: String = "",
        /** The book's own table of contents: each line's link and title. */
        contents: List<Pair<String, String>> = listOf("text.xhtml" to "Loomings"),
    ): File {
        val pages =
            chapters.indices.map { if (it == 0) "text.$extension" else "text${it + 1}.$extension" }
        val layout = if (fixed) """<meta property="rendition:layout">pre-paginated</meta>""" else ""
        val direction = if (rightToLeft) " page-progression-direction=\"rtl\"" else ""
        val coverItem =
            if (cover == null) ""
            else
                """<item id="c" href="images/the%20cover.png" media-type="image/png" properties="cover-image"/>"""
        val opf =
            """<?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:opf="http://www.idpf.org/2007/opf">
                <dc:identifier id="id">urn:kendai:sample:${file.name}</dc:identifier>
                <dc:language>en</dc:language>
                <dc:title>$title</dc:title>
                ${if (description.isEmpty()) "" else "<dc:description>$description</dc:description>"}
                $creators
                <meta property="belongs-to-collection" id="s">Sea stories</meta>
                <meta property="group-position" refines="#s">2</meta>
                $layout
              </metadata>
              <manifest>
                <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                ${pages.joinToString("") { page -> """<item id="${page.substringBefore('.')}" href="$page" media-type="application/xhtml+xml"/>""" }}
                $coverItem
              </manifest>
              <spine$direction>${pages.joinToString("") { """<itemref idref="${it.substringBefore('.')}"/>""" }}</spine>
            </package>"""
                .trimIndent()
        return zip(
            file,
            "mimetype" to "application/epub+zip".toByteArray(),
            "META-INF/container.xml" to
                """
                <?xml version="1.0"?>
                                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                                  <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
                                </container>
                """
                    .trimIndent()
                    .toByteArray(),
            "OEBPS/content.opf" to opf.toByteArray(),
            "OEBPS/nav.xhtml" to navOf(contents).toByteArray(),
            *pages
                .zip(chapters) { page, body ->
                    "OEBPS/$page" to
                        "<html xmlns=\"http://www.w3.org/1999/xhtml\"><body>$body</body></html>"
                            .toByteArray()
                }
                .toTypedArray(),
            *(if (cover == null) emptyArray() else arrayOf("OEBPS/images/the cover.png" to cover)),
            *(if (locked) arrayOf("META-INF/license.lcpl" to "{}".toByteArray()) else emptyArray()),
        )
    }

    /** An EPUB 3's own table of contents, of its [lines]: each one's link and title. */
    private fun navOf(lines: List<Pair<String, String>>) =
        """<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">""" +
            """<body><nav epub:type="toc"><ol>""" +
            lines.joinToString("") { (href, title) -> """<li><a href="$href">$title</a></li>""" } +
            "</ol></nav></body></html>"

    /** An FB2 with its title, [authors], series and a cover kept as Base64, after its [chapter]. */
    fun fb2(
        file: File,
        title: String = "The Valley of Fear",
        chapter: String = "Chapter one.",
        authors: String =
            "<author><first-name>Arthur</first-name><middle-name>Conan</middle-name>" +
                "<last-name>Doyle</last-name></author>",
        more: String = "",
    ): File {
        file.writeText(
            """<?xml version="1.0" encoding="UTF-8"?>
            <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink">
              <description>
                <title-info>
                  $authors
                  <book-title>$title</book-title>
                  <coverpage><image l:href="#cover.png"/></coverpage>
                  <sequence name="Sherlock Holmes" number="4"/>
                  $more
                </title-info>
              </description>
              <body><section><p>$chapter</p></section></body>
              <binary id="cover.png" content-type="image/png">${Base64.getMimeEncoder().encodeToString(PNG)}</binary>
            </FictionBook>"""
                .trimIndent()
        )
        return file
    }

    /**
     * A CBZ with pages numbered the way people do and, unless it's [plain], a ComicInfo.xml, which
     * says the comic is read right to left if it's [manga]. It's written in UTF-8, or in the
     * [encoding] it says it's in.
     */
    fun cbz(
        file: File,
        manga: Boolean = false,
        plain: Boolean = false,
        writer: String = "Winsor McCay",
        number: String = "1",
        more: String = "",
        encoding: Charset? = null,
    ): File {
        val declared = encoding?.let { " encoding=\"${it.name()}\"" }.orEmpty()
        val info =
            "<?xml version=\"1.0\"$declared?><ComicInfo><Series>Little Nemo</Series>" +
                "<Number>$number</Number><Writer>$writer</Writer>$more" +
                (if (manga) "<Manga>YesAndRightToLeft</Manga>" else "") +
                "</ComicInfo>"
        val bytes = info.toByteArray(encoding ?: Charsets.UTF_8)
        return zip(
            file,
            "page10.png" to byteArrayOf(1, 2, 3),
            "page2.png" to PNG,
            "__MACOSX/page1.png" to byteArrayOf(9),
            *(if (plain) emptyArray() else arrayOf("ComicInfo.xml" to bytes)),
        )
    }

    fun text(file: File, text: String): File {
        file.writeText(text)
        return file
    }

    private fun zip(file: File, vararg entries: Pair<String, ByteArray>): File {
        file.parentFile?.mkdirs()
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return file
    }
}
