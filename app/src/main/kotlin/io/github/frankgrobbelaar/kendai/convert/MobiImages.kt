package io.github.frankgrobbelaar.kendai.convert

import java.io.IOException

/**
 * The pictures a MOBI holds, each fitted for it ([MobiPictures.fit]) and kept once, whichever page
 * shows it. Numbered from 1, as the book's `recindex` counts them. The cover comes first, and the
 * thumbnail Kindles show in their libraries after it, when the book has a cover. Each goes into
 * [spool] as it's made, so only the one being fitted is in memory.
 */
internal class MobiImages(private val epub: EpubSource, private val spool: RecordSpool) {
    private val numbers = mutableMapOf<String, Int?>()

    /** How many pictures there are, in the order they'll be records. */
    val count: Int
        get() = spool.size

    /** The cover's place among the pictures, counting from 0, or null if the book has none. */
    var cover: Int? = null
        private set

    /** The thumbnail's place among the pictures, counting from 0, or null. */
    var thumbnail: Int? = null
        private set

    /** The bytes of the picture at [index], counting from 0. */
    fun bytesOf(index: Int): ByteArray = spool[index]

    /** Takes the cover and its thumbnail in first, so they're the first records. */
    fun addCover() {
        val path = epub.cover ?: return
        val fitted = load(path)
        numbers[path] = fitted?.let { spool.add(it) + 1 }
        if (fitted == null) return
        cover = count - 1
        MobiPictures.thumbnail(fitted)?.let { thumbnail = spool.add(it) }
    }

    /** The number of the picture at [path] in the EPUB, or null if there's none to show. */
    fun numberOf(path: String): Int? {
        if (path in numbers) return numbers.getValue(path)
        val number = load(path)?.let { spool.add(it) + 1 }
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
