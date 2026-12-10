package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.files.Source

/**
 * A Kindle book's details and cover, from the headers in its first record: the EXTH records hold
 * the title, the author and which picture is the cover. A book locked with DRM still says these.
 */
internal object KindleDetails {
    fun read(source: Source, fallback: Details): Found =
        KindleFile.open(source).use { kindle ->
            val headers = kindle.first
            val title =
                headers.exth.text(Exth.UPDATED_TITLE)
                    ?: headers.fullName.ifBlank { null }
                    ?: fallback.title
            val author = headers.exth.text(Exth.AUTHOR).orEmpty()
            Found(fallback.copy(title = title, author = author), coverOf(kindle))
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
