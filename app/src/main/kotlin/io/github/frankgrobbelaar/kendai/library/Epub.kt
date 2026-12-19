package io.github.frankgrobbelaar.kendai.library

import java.io.StringReader
import java.net.URLDecoder
import org.xmlpull.v1.XmlPullParser

/** An EPUB's details and cover, from its package document (the OPF). */
internal object Epub {
    /** The details of the EPUB [zip] holds, with its [cover] if it's wanted. */
    fun read(zip: Zip, fallback: Details, cover: Boolean = true): Found {
        val opfPath = zip.textOf(CONTAINER)?.let(::rootfileOf) ?: return Found(fallback)
        val opf = parse(zip.textOf(opfPath) ?: return Found(fallback))
        val authors = tidied(opf.authors.map { Author(it.name, opf.sortNameOf(it)) })
        val details =
            Details(
                title = opf.title.ifBlank { fallback.title },
                author = authors.firstOrNull()?.name.orEmpty(),
                series = opf.series,
                seriesIndex = seriesIndexOf(opf.number),
                seriesNumber = seriesNumberOf(opf.number),
                authors = authors,
                description = descriptionOf(opf.description),
                language = opf.language,
            )
        val picture =
            if (cover) opf.coverHref()?.let { zip.coverOf(resolve(opfPath, it)) } else null
        return Found(details, picture)
    }

    /** The package document's path, from `META-INF/container.xml`. */
    private fun rootfileOf(container: String): String? {
        val parser = parserOf(container)
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG && local(parser.name) == "rootfile") {
                return parser.getAttributeValue(null, "full-path")
            }
        }
        return null
    }

    private fun parse(xml: String): Opf {
        val parser = parserOf(xml)
        val opf = Opf()
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType != XmlPullParser.START_TAG) continue
            when (local(parser.name)) {
                "title" -> if (opf.title.isEmpty()) opf.title = parser.nextText().trim()
                "description" -> if (opf.description.isEmpty()) opf.description = parser.allText()
                "language" -> if (opf.language.isEmpty()) opf.language = parser.nextText().trim()
                "creator" -> creator(parser, opf)
                "meta" -> meta(parser, opf)
                "item" ->
                    opf.items +=
                        Item(
                            id = parser.getAttributeValue(null, "id").orEmpty(),
                            href = parser.getAttributeValue(null, "href").orEmpty(),
                            mediaType = parser.getAttributeValue(null, "media-type").orEmpty(),
                            properties = parser.getAttributeValue(null, "properties").orEmpty(),
                        )
            }
        }
        return opf
    }

    /**
     * A creator of the book, with EPUB 2's role for them and name to sort them by, if it has them.
     */
    private fun creator(parser: XmlPullParser, opf: Opf) {
        val id = parser.getAttributeValue(null, "id")
        val fileAs = parser.attribute("file-as")
        val role = parser.attribute("role")
        val name = parser.nextText().trim()
        if (name.isNotEmpty()) opf.creators += Creator(name, id, fileAs, role)
    }

    /**
     * EPUB 2's named metas (the cover, Calibre's series), EPUB 3's collections, and what refines
     * them and the creators, with the creators' roles.
     */
    private fun meta(parser: XmlPullParser, opf: Opf) {
        val content = parser.getAttributeValue(null, "content").orEmpty()
        when (parser.getAttributeValue(null, "name")) {
            "cover" -> opf.coverId = content
            "calibre:series" -> opf.calibreSeries = content.trim()
            "calibre:series_index" -> opf.calibreNumber = content.trim()
        }
        when (val property = parser.getAttributeValue(null, "property")) {
            "belongs-to-collection" ->
                opf.collections += parser.getAttributeValue(null, "id") to parser.nextText().trim()
            "collection-type",
            "group-position",
            "file-as" ->
                parser.getAttributeValue(null, "refines")?.let { refines ->
                    opf.refinements[refines.trim().removePrefix("#") to property] =
                        parser.nextText().trim()
                }
            // A creator can have several roles, as an author who drew the pictures too.
            "role" ->
                parser.getAttributeValue(null, "refines")?.let { refines ->
                    opf.roles.getOrPut(refines.trim().removePrefix("#"), ::mutableSetOf) +=
                        parser.nextText().trim()
                }
        }
    }

    private class Opf {
        var title = ""
        var description = ""
        var language = ""
        val creators = mutableListOf<Creator>()
        var calibreSeries = ""
        var calibreNumber = ""

        /** EPUB 3's collections, each by its id, if it has one, and its name. */
        val collections = mutableListOf<Pair<String?, String>>()

        /** What the metas refining an element say: by its id and their property. */
        val refinements = mutableMapOf<Pair<String, String>, String>()

        /** EPUB 3's roles for the creators, by their ids. */
        val roles = mutableMapOf<String, MutableSet<String>>()
        var coverId: String? = null
        val items = mutableListOf<Item>()

        /**
         * EPUB 3's collection of the type series, or else the first with no type, as Clean up
         * writes it; or else Calibre's series, which EPUB 2 books have.
         */
        private val collection: Pair<String?, String>?
            get() =
                collections.firstOrNull { typeOf(it) == "series" }
                    ?: collections.firstOrNull { typeOf(it) == null }

        val series: String
            get() = collection?.second ?: calibreSeries

        /** The book's number in its series, as the book writes it. */
        val number: String
            get() {
                val collection = collection ?: return calibreNumber
                return collection.first?.let { refinements[it to "group-position"] }.orEmpty()
            }

        /**
         * The creators who wrote the book: those whose role is author, or who have none, as the
         * translators, illustrators and others the book names aren't; or, as in an anthology whose
         * editors alone are named, every creator, if none did.
         */
        val authors: List<Creator>
            get() = creators.filter(::wrote).ifEmpty { creators }

        private fun wrote(creator: Creator): Boolean {
            val all = setOfNotNull(creator.role) + creator.id?.let { roles[it] }.orEmpty()
            return all.isEmpty() || all.any { it.trim().equals(AUTHOR, ignoreCase = true) }
        }

        /** The name to sort [creator] by: EPUB 2's, else EPUB 3's, else nothing. */
        fun sortNameOf(creator: Creator): String =
            creator.fileAs ?: creator.id?.let { refinements[it to "file-as"] }.orEmpty()

        private fun typeOf(collection: Pair<String?, String>): String? =
            collection.first?.let { refinements[it to "collection-type"] }

        /** EPUB 3's cover-image, else EPUB 2's cover meta, else a picture that says it's one. */
        fun coverHref(): String? {
            val pictures = items.filter { it.mediaType.startsWith("image/") }
            return (pictures.find { "cover-image" in it.properties.split(' ') }
                    ?: pictures.find { it.id == coverId }
                    ?: pictures.find {
                        "cover" in it.id.lowercase() || "cover" in it.href.lowercase()
                    })
                ?.href
        }
    }

    /**
     * A creator, by the [id] metas refine it by, and with EPUB 2's name to sort it by and its role
     * (MARC's relator code, as "aut" for an author or "trl" for a translator).
     */
    private class Creator(val name: String, val id: String?, val fileAs: String?, val role: String?)

    private class Item(
        val id: String,
        val href: String,
        val mediaType: String,
        val properties: String,
    )

    /** [href], relative to the package document at [opfPath], as a path in the zip. */
    fun resolve(opfPath: String, href: String): String {
        val decoded = percentDecoded(href)
        val folder = opfPath.substringBeforeLast('/', "")
        val parts = ArrayDeque<String>()
        for (part in (if (folder.isEmpty()) decoded else "$folder/$decoded").split('/')) {
            when (part) {
                "",
                "." -> Unit
                ".." -> parts.removeLastOrNull()
                else -> parts.addLast(part)
            }
        }
        return parts.joinToString("/")
    }

    /** [text] with its `%20`s and the like read, or as it is if a stray `%` makes it not one. */
    fun percentDecoded(text: String): String =
        try {
            URLDecoder.decode(text.replace("+", "%2B"), "UTF-8")
        } catch (_: IllegalArgumentException) {
            text
        }

    private fun parserOf(xml: String): XmlPullParser =
        bookXmlParser().apply { setInput(StringReader(xml)) }

    private const val CONTAINER = "META-INF/container.xml"

    /** MARC's relator code for an author. */
    private const val AUTHOR = "aut"
}

/**
 * The text of the element the parser is at the start of, with that of any elements it holds, as a
 * description written with HTML's elements in it has: `nextText` takes none. Leaves the parser at
 * the element's end.
 */
internal fun XmlPullParser.allText(): String {
    val start = depth
    val text = StringBuilder()
    while (next() != XmlPullParser.END_DOCUMENT) {
        when (eventType) {
            XmlPullParser.TEXT -> text.append(this.text)
            XmlPullParser.END_TAG -> if (depth == start) break
        }
    }
    return text.toString()
}

/** An element's name without its namespace prefix: `dc:title` is `title`. */
internal fun local(name: String): String = name.substringAfter(':')
