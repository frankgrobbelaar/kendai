package io.github.frankgrobbelaar.kendai.library

import java.io.StringReader
import java.net.URLDecoder
import org.xmlpull.v1.XmlPullParser

/** An EPUB's details and cover, from its package document (the OPF). */
internal object Epub {
    fun read(zip: Zip, fallback: Details): Found {
        val opfPath = zip.textOf(CONTAINER)?.let(::rootfileOf) ?: return Found(fallback)
        val opf = parse(zip.textOf(opfPath) ?: return Found(fallback))
        val details =
            Details(
                title = opf.title.ifBlank { fallback.title },
                author = opf.creator,
                series = opf.series,
                seriesIndex = seriesIndexOf(opf.number),
                seriesNumber = opf.number,
            )
        return Found(details, opf.coverHref()?.let { zip.coverOf(resolve(opfPath, it)) })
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
                "creator" -> if (opf.creator.isEmpty()) opf.creator = parser.nextText().trim()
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

    /** EPUB 2's named metas (the cover, Calibre's series) and EPUB 3's collections. */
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
            "group-position" ->
                parser.getAttributeValue(null, "refines")?.let { refines ->
                    opf.refinements[refines.trim().removePrefix("#") to property] =
                        parser.nextText().trim()
                }
        }
    }

    private class Opf {
        var title = ""
        var creator = ""
        var calibreSeries = ""
        var calibreNumber = ""

        /** EPUB 3's collections, each by its id, if it has one, and its name. */
        val collections = mutableListOf<Pair<String?, String>>()

        /** What the metas refining an element say: by its id and their property. */
        val refinements = mutableMapOf<Pair<String, String>, String>()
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

    private class Item(
        val id: String,
        val href: String,
        val mediaType: String,
        val properties: String,
    )

    /** [href], relative to the package document at [opfPath], as a path in the zip. */
    private fun resolve(opfPath: String, href: String): String {
        val decoded = URLDecoder.decode(href.replace("+", "%2B"), "UTF-8")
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

    private fun parserOf(xml: String): XmlPullParser =
        bookXmlParser().apply { setInput(StringReader(xml)) }

    private const val CONTAINER = "META-INF/container.xml"
}

/** An element's name without its namespace prefix: `dc:title` is `title`. */
internal fun local(name: String): String = name.substringAfter(':')
