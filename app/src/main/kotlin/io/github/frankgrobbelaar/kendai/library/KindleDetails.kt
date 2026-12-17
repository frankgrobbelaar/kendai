package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.files.Source

/**
 * A Kindle book's details and cover, from the headers in its first record: the EXTH records hold
 * the title, the author and which picture is the cover. A book locked with DRM still says these.
 */
internal object KindleDetails {
    /** The details of the Kindle book [source] reads, with its [cover] if it's wanted. */
    fun read(source: Source, fallback: Details, cover: Boolean = true): Found =
        KindleFile.open(source).use { kindle ->
            val headers = kindle.first
            val title =
                headers.exth.text(Exth.UPDATED_TITLE)
                    ?: headers.fullName.ifBlank { null }
                    ?: fallback.title
            // A record for each author.
            val authors = headers.exth.texts(Exth.AUTHOR)
            Found(
                fallback.copy(
                    title = title,
                    author = authors.firstOrNull().orEmpty(),
                    authors = tidied(authors.map(::Author)),
                    description =
                        headers.exth.text(Exth.DESCRIPTION)?.let(::descriptionOf).orEmpty(),
                    language = headers.exth.text(Exth.LANGUAGE).orEmpty(),
                ),
                if (cover) coverOf(kindle) else null,
            )
        }

    /** The cover's picture, or else its thumbnail, as the book holds it; null if it has neither. */
    private fun coverOf(kindle: KindleFile): ByteArray? {
        val first = kindle.firstResourceOf(kindle.first) ?: return null
        return listOf(Exth.COVER, Exth.THUMBNAIL).firstNotNullOfOrNull { type ->
            kindle.first.exth
                .number(type)
                ?.let { first + it }
                ?.takeIf { it < kindle.recordCount }
                ?.let { kindle.record(it.toInt()) }
                ?.takeIf(::pictureMagic)
        }
    }
}
