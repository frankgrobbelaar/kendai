package io.github.frankgrobbelaar.kendai.convert

import java.io.IOException

/**
 * The pictures a MOBI holds, each fitted for it ([MobiPictures.fit]) and kept once, whichever page
 * shows it. Numbered from 1, as the book's `recindex` counts them. The cover comes first, and the
 * thumbnail Kindles show in their libraries after it, when the book has a cover.
 */
internal class MobiImages(private val epub: EpubSource) {
    private val fitted = mutableListOf<ByteArray>()
    private val numbers = mutableMapOf<String, Int?>()

    /** The pictures' bytes, in the order they'll be records. */
    val all: List<ByteArray>
        get() = fitted

    /** The cover's place among the pictures, counting from 0, or null if the book has none. */
    var cover: Int? = null
        private set

    /** The thumbnail's place among the pictures, counting from 0, or null. */
    var thumbnail: Int? = null
        private set

    /** Takes the cover and its thumbnail in first, so they're the first records. */
    fun addCover() {
        val path = epub.cover ?: return
        val number = numberOf(path) ?: return
        cover = number - 1
        MobiPictures.thumbnail(fitted[number - 1])?.let {
            fitted += it
            thumbnail = fitted.lastIndex
        }
    }

    /** The number of the picture at [path] in the EPUB, or null if there's none to show. */
    fun numberOf(path: String): Int? {
        if (path in numbers) return numbers.getValue(path)
        val number =
            load(path)?.let {
                fitted += it
                fitted.size
            }
        // Remembered even if there's none, so a picture that can't be shown isn't tried again.
        numbers[path] = number
        return number
    }

    /**
     * The picture at [path] fitted for a MOBI, or null if it's missing, too big to read or not one.
     */
    private fun load(path: String): ByteArray? =
        try {
            epub.bytesOf(path)?.let(MobiPictures::fit)
        } catch (_: IOException) {
            // A picture too big to read is left out, as one that's missing is.
            null
        }
}
