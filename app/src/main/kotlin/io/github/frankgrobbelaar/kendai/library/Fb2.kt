package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.files.Source
import java.util.Base64
import org.xmlpull.v1.XmlPullParser

/**
 * An FB2 book's details and cover, read as it streams past: the description comes first, the
 * cover's picture last, as a Base64 binary.
 */
internal object Fb2 {
    /**
     * The details of the FB2 book [source] reads, with its [cover] if it's wanted; if it isn't, the
     * book is read only as far as its title-info, where the details are.
     */
    fun read(source: Source, fallback: Details, cover: Boolean = true): Found =
        source.inputStream().buffered().use { input ->
            val parser = bookXmlParser(forgiving = true).apply { setInput(input, null) }
            val book = Book(wantsCover = cover)
            while (!book.done && parser.next() != XmlPullParser.END_DOCUMENT) {
                when (parser.eventType) {
                    XmlPullParser.START_TAG -> book.start(parser)
                    XmlPullParser.TEXT -> book.text(parser.text)
                    XmlPullParser.END_TAG -> book.end(local(parser.name))
                }
            }
            val authors = tidied(book.authors)
            Found(
                Details(
                    title = book.title.ifBlank { fallback.title },
                    author = authors.firstOrNull()?.name.orEmpty(),
                    series = book.series,
                    seriesIndex = seriesIndexOf(book.number),
                    seriesNumber = seriesNumberOf(book.number),
                    authors = authors,
                    description = book.description,
                    language = book.language,
                ),
                book.cover,
            )
        }

    private class Book(private val wantsCover: Boolean) {
        var title = ""
        val authors = mutableListOf<Author>()
        private var first = ""
        private var middle = ""
        private var last = ""
        private var nickname = ""
        var series = ""
        var number = ""
        var coverId: String? = null
        var cover: ByteArray? = null
        var language = ""

        /** The annotation's paragraphs, as far as they've been read, and the one being read. */
        private val paragraphs = mutableListOf<String>()
        private val paragraph = StringBuilder()
        private var inTitleInfo = false
        private var inAuthor = false
        private var inAnnotation = false

        /** Whether the title-info, with all the details but the cover's picture, has been read. */
        private var described = false

        /** Whether all that's wanted has been read: the details, and the cover if it's wanted. */
        val done: Boolean
            get() = cover != null || (!wantsCover && described)

        fun start(parser: XmlPullParser) {
            val name = local(parser.name)
            when {
                name == "title-info" -> inTitleInfo = true
                name == "binary" -> binary(parser)
                !inTitleInfo -> Unit
                name == "book-title" -> title = parser.nextText().trim()
                name == "author" -> startAuthor()
                inAuthor -> author(name, parser)
                name == "annotation" -> inAnnotation = true
                // Its paragraphs, and pictures that aren't the cover.
                inAnnotation -> Unit
                name == "lang" -> language = parser.nextText().trim()
                name == "sequence" && series.isEmpty() -> {
                    series = parser.getAttributeValue(null, "name").orEmpty()
                    number = parser.getAttributeValue(null, "number")?.trim().orEmpty()
                }
                name == "image" -> coverId = hrefOf(parser)?.removePrefix("#")
            }
        }

        /** What the book says it's about, its paragraphs parted by blank lines. */
        val description: String
            get() = paragraphs.joinToString("\n\n")

        fun text(text: String) {
            if (inAnnotation) paragraph.append(text)
        }

        fun end(name: String) {
            when (name) {
                "annotation" ->
                    if (inAnnotation) {
                        endParagraph()
                        inAnnotation = false
                    }
                "p" -> if (inAnnotation) endParagraph()
                "title-info" -> {
                    inTitleInfo = false
                    described = true
                }
                "author" ->
                    if (inAuthor) {
                        inAuthor = false
                        authors += authorOf(first, middle, last, nickname)
                    }
            }
        }

        private fun endParagraph() {
            tidy(paragraph.toString()).takeIf { it.isNotEmpty() }?.let(paragraphs::add)
            paragraph.clear()
        }

        private fun startAuthor() {
            inAuthor = true
            first = ""
            middle = ""
            last = ""
            nickname = ""
        }

        private fun author(name: String, parser: XmlPullParser) {
            when (name) {
                "first-name" -> first = parser.nextText().trim()
                "middle-name" -> middle = parser.nextText().trim()
                "last-name" -> last = parser.nextText().trim()
                "nickname" -> nickname = parser.nextText().trim()
            }
        }

        private fun binary(parser: XmlPullParser) {
            val id = parser.getAttributeValue(null, "id")
            if (id != null && id == coverId) {
                cover = Base64.getMimeDecoder().decode(parser.nextText().trim())
            }
        }

        /** An image's link, whatever its namespace prefix: `l:href`, `xlink:href`. */
        private fun hrefOf(parser: XmlPullParser): String? = parser.attribute("href")
    }

    /**
     * An author by their [first], [middle] and [last] names, sorted by their last name before the
     * others if they have one; or, with none of them, by the [nickname] they write under.
     */
    private fun authorOf(first: String, middle: String, last: String, nickname: String): Author {
        val given = listOf(first, middle).filter { it.isNotBlank() }.joinToString(" ")
        val name = listOf(given, last).filter { it.isNotBlank() }.joinToString(" ")
        return if (name.isEmpty()) {
            Author(nickname)
        } else {
            Author(
                name,
                sortName = if (last.isBlank() || given.isEmpty()) last else "$last, $given",
            )
        }
    }
}
