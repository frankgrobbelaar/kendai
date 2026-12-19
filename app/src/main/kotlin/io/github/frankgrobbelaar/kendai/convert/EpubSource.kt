package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.files.FileSource
import io.github.frankgrobbelaar.kendai.library.Epub
import io.github.frankgrobbelaar.kendai.library.Zip
import io.github.frankgrobbelaar.kendai.library.local
import io.github.frankgrobbelaar.kendai.library.textOf
import java.io.Closeable
import java.io.File
import java.io.IOException
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser

/** What an EPUB says about itself, as a MOBI says it. */
internal class EpubDetails(
    val title: String,
    val authors: List<String>,
    val language: String,
    val publisher: String,
    val description: String,
    val isbn: String,
    val date: String,
    /** Whether its pages turn from right to left. */
    val rightToLeft: Boolean,
)

/**
 * A line of an EPUB's contents: its [title], the file and [fragment] it points at, and its depth.
 */
internal class ContentsEntry(
    val title: String,
    val path: String,
    val fragment: String,
    val depth: Int,
)

/**
 * An EPUB read for converting: its details, its chapters in reading order (as paths in the ZIP),
 * the contents its navigation gives and the path of its cover. Its files are read as they're asked
 * for. One locked with DRM, or whose structure is damaged, is refused as the other converters
 * refuse theirs.
 */
internal class EpubSource
private constructor(
    private val zip: Zip,
    val details: EpubDetails,
    val chapters: List<String>,
    val contents: List<ContentsEntry>,
    val cover: String?,
) : Closeable {
    /** The file at [path] in the EPUB, or null if there's none. */
    fun bytesOf(path: String): ByteArray? = zip.bytesOf(path)

    override fun close() = zip.close()

    companion object {
        /**
         * Opens the EPUB [file], which the result owns, called [fallbackTitle] if it has no title;
         * throws a ConvertException or IOException.
         */
        fun open(file: File, fallbackTitle: String): EpubSource {
            // The ZIP reads the file on its own; the source was only to say it's on the device.
            val zip = FileSource(file).use { Zip.of(it) }
            var opened: EpubSource? = null
            try {
                if (isLocked(zip)) throw ConvertException(ConvertFailure.Locked)
                opened = read(zip, fallbackTitle)
                return opened
            } finally {
                // Whatever stopped it opening, the ZIP is closed again.
                if (opened == null) zip.close()
            }
        }

        /**
         * Whether the EPUB's files are encrypted by anything but the fonts' obfuscation, which
         * hides nothing from a reader.
         */
        private fun isLocked(zip: Zip): Boolean {
            val encryption = zip.textOf(ENCRYPTION) ?: return false
            val methods =
                Jsoup.parse(encryption, "", Parser.xmlParser()).allElements.filter {
                    local(it.normalName()) == "encryptionmethod"
                }
            return methods.any { it.attr("Algorithm") !in FONT_OBFUSCATION }
        }

        private fun read(zip: Zip, fallbackTitle: String): EpubSource {
            val container = zip.textOf(CONTAINER) ?: damaged("No container.xml")
            val opfPath =
                xml(container).byLocal("rootfile").firstOrNull()?.attr("full-path")?.takeIf {
                    it.isNotBlank()
                } ?: damaged("No package document")
            val opf = xml(zip.textOf(opfPath) ?: damaged("No $opfPath"))
            val manifest = opf.byLocal("item").associateBy { it.attr("id") }
            val spine = opf.byLocal("spine").firstOrNull() ?: damaged("No spine")
            val chapters =
                spine
                    .children()
                    .filter { local(it.normalName()) == "itemref" }
                    .mapNotNull { manifest[it.attr("idref")] }
                    .filter { it.attr("media-type") in PAGES }
                    .map { Epub.resolve(opfPath, it.attr("href")) }
            if (chapters.isEmpty()) damaged("A book with no chapters")
            val pathOf = { item: Element -> Epub.resolve(opfPath, item.attr("href")) }
            val nav = manifest.values.firstOrNull { "nav" in it.attr("properties").split(' ') }
            val ncx =
                manifest[spine.attr("toc")]
                    ?: manifest.values.firstOrNull { it.attr("media-type") == NCX }
            val contents =
                nav?.let { navigationOf(zip, pathOf(it)) }
                    ?: ncx?.let { ncxOf(zip, pathOf(it)) }
                    ?: emptyList()
            val coverId =
                opf.byLocal("meta").firstOrNull { it.attr("name") == "cover" }?.attr("content")
            val cover =
                (manifest.values.firstOrNull { "cover-image" in it.attr("properties").split(' ') }
                        ?: manifest[coverId])
                    ?.takeIf { it.attr("media-type").startsWith("image/") }
                    ?.let(pathOf)
            val rtl = spine.attr("page-progression-direction").equals("rtl", ignoreCase = true)
            return EpubSource(zip, detailsOf(opf, rtl, fallbackTitle), chapters, contents, cover)
        }

        private fun detailsOf(
            opf: Element,
            rightToLeft: Boolean,
            fallbackTitle: String,
        ): EpubDetails {
            fun first(name: String) = opf.byLocal(name).firstOrNull()?.text()?.trim().orEmpty()
            val creators = opf.byLocal("creator")
            val authors =
                creators
                    .filter {
                        it.attributeNamed("role").let { role -> role.isEmpty() || role == "aut" }
                    }
                    .ifEmpty { creators }
                    .map { it.text().trim() }
                    .filter { it.isNotEmpty() }
            return EpubDetails(
                title = first("title").ifEmpty { fallbackTitle },
                authors = authors,
                language = first("language"),
                publisher = first("publisher"),
                description = first("description"),
                isbn = opf.byLocal("identifier").firstNotNullOfOrNull(::isbnOf).orEmpty(),
                date = first("date"),
                rightToLeft = rightToLeft,
            )
        }

        /** The ISBN [identifier] holds, in any of the ways books give it, or null. */
        private fun isbnOf(identifier: Element): String? {
            val text = identifier.text().trim()
            val digits = text.removePrefix(ISBN_URN).replace("-", "")
            val shaped = digits.length in ISBN_LENGTHS && digits.all { it.isDigit() || it in "xX" }
            val declared =
                text.startsWith(ISBN_URN) ||
                    identifier.attributeNamed("scheme").equals("isbn", true)
            return digits.takeIf { shaped && (declared || digits.all(Char::isDigit)) }
        }

        /** The contents EPUB 3's navigation document at [path] gives, or null if it has none. */
        private fun navigationOf(zip: Zip, path: String): List<ContentsEntry>? {
            val document = Jsoup.parse(zip.textOf(path) ?: return null)
            val navs = document.select("nav")
            val toc =
                navs.firstOrNull { "toc" in it.attr("epub:type").split(' ') } ?: navs.firstOrNull()
            val list = toc?.children()?.firstOrNull { it.normalName() == "ol" } ?: return null
            return buildList { addNavigation(list, path, 0) }.ifEmpty { null }
        }

        private fun MutableList<ContentsEntry>.addNavigation(
            list: Element,
            at: String,
            depth: Int,
        ) {
            for (item in list.children().filter { it.normalName() == "li" }) {
                val link = item.children().firstOrNull { it.normalName() in LABELS }
                val title = link?.text()?.trim().orEmpty()
                val href = link?.takeIf { it.normalName() == "a" }?.attr("href").orEmpty()
                if (title.isNotEmpty() && href.isNotEmpty()) add(entry(title, at, href, depth))
                item
                    .children()
                    .firstOrNull { it.normalName() == "ol" }
                    ?.let {
                        addNavigation(it, at, depth + 1)
                    }
            }
        }

        /** The contents EPUB 2's NCX at [path] gives, or null if it has none. */
        private fun ncxOf(zip: Zip, path: String): List<ContentsEntry>? {
            val map = xml(zip.textOf(path) ?: return null).byLocal("navmap").firstOrNull()
            return map?.let { buildList { addPoints(it, path, 0) } }?.ifEmpty { null }
        }

        private fun MutableList<ContentsEntry>.addPoints(parent: Element, at: String, depth: Int) {
            for (point in parent.children().filter { local(it.normalName()) == "navpoint" }) {
                val title = point.byLocal("text").firstOrNull()?.text()?.trim().orEmpty()
                val src = point.children().firstOrNull { local(it.normalName()) == "content" }
                if (title.isNotEmpty() && src != null) add(entry(title, at, src.attr("src"), depth))
                addPoints(point, at, depth + 1)
            }
        }

        private fun entry(title: String, at: String, href: String, depth: Int) =
            ContentsEntry(
                title,
                Epub.resolve(at, href.substringBefore('#')),
                Epub.percentDecoded(href.substringAfter('#', "")),
                depth,
            )

        private fun damaged(why: String): Nothing = throw IOException(why)

        private fun xml(text: String): Element = Jsoup.parse(text, "", Parser.xmlParser())

        private const val CONTAINER = "META-INF/container.xml"
        private const val ENCRYPTION = "META-INF/encryption.xml"
        private const val ISBN_URN = "urn:isbn:"
        private const val NCX = "application/x-dtbncx+xml"
        private val ISBN_LENGTHS = 10..13
        private val LABELS = setOf("a", "span")
        private val PAGES = setOf("application/xhtml+xml", "text/html")
        private val FONT_OBFUSCATION =
            setOf("http://www.idpf.org/2008/embedding", "http://ns.adobe.com/pdf/enc#RC")
    }
}

/** The elements in this one, itself included, called [name] whatever their namespace prefix. */
private fun Element.byLocal(name: String): List<Element> = allElements.filter {
    local(it.normalName()) == name
}

/** The value of the attribute called [name] whatever its namespace prefix, or "". */
private fun Element.attributeNamed(name: String): String =
    attributes().firstOrNull { local(it.key) == name }?.value.orEmpty()
