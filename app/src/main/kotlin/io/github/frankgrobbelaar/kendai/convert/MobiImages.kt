package io.github.frankgrobbelaar.kendai.convert

import java.io.IOException

/**
 * The pictures a MOBI holds, each fitted for it ([fit], [MobiPictures.fit] for a MOBI 6) and kept
 * once, whichever page shows it; a KF8 book's fonts too. Numbered from 1, as the book's `recindex`
 * and `kindle:embed` addresses count them. The cover comes first, and the thumbnail Kindles show in
 * their libraries after it, when the book has a cover. Each goes into [spool] as it's made, so only
 * the one being fitted is in memory.
 */
internal class MobiImages(
    private val epub: EpubSource,
    private val spool: RecordSpool,
    private val fit: (ByteArray) -> ByteArray? = MobiPictures::fit,
) {
    private val numbers = mutableMapOf<String, Int?>()
    private val fonts = mutableMapOf<String, Int?>()
    private val types = mutableMapOf<Int, String>()

    /** How many pictures and fonts there are, in the order they'll be records. */
    val count: Int
        get() = spool.size

    /** The cover's place among the pictures, counting from 0, or null if the book has none. */
    var cover: Int? = null
        private set

    /** The thumbnail's place among the pictures, counting from 0, or null. */
    var thumbnail: Int? = null
        private set

    /** The bytes of the picture or font at [index], counting from 0. */
    fun bytesOf(index: Int): ByteArray = spool[index]

    /** The media type of the picture numbered [number], or null if it's a font or there's none. */
    fun typeOf(number: Int): String? = types[number]

    /** Takes the cover and its thumbnail in first, so they're the first records. */
    fun addCover() {
        val path = epub.cover ?: return
        val fitted = load(path)
        numbers[path] = fitted?.let(::add)
        if (fitted == null) return
        cover = count - 1
        MobiPictures.thumbnail(fitted)?.let { thumbnail = add(it) - 1 }
    }

    /** The number of the picture at [path] in the EPUB, or null if there's none to show. */
    fun numberOf(path: String): Int? {
        if (path in numbers) return numbers.getValue(path)
        val number = load(path)?.let(::add)
        // Remembered even if there's none, so a picture that can't be shown isn't tried again.
        numbers[path] = number
        return number
    }

    /**
     * The number of the font at [path] in the EPUB, as a KF8 book holds it, or null if it's missing
     * or isn't a font a Kindle can show: TrueType or OpenType, or a WOFF font made the one it
     * holds.
     */
    fun fontNumberOf(path: String): Int? {
        if (path in fonts) return fonts.getValue(path)
        val font = read(path)?.let { Woff.fontOf(it) ?: it }?.takeIf(KindleFont::isKindleFont)
        val number = font?.let { spool.add(KindleFont.encode(it)) + 1 }
        fonts[path] = number
        return number
    }

    private fun add(picture: ByteArray): Int {
        val number = spool.add(picture) + 1
        pictureTypeOf(picture)?.let { types[number] = it }
        return number
    }

    /** The picture at [path] in the EPUB fitted, or null if it's missing, too big or not one. */
    private fun load(path: String): ByteArray? = read(path)?.let(fit)

    private fun read(path: String): ByteArray? =
        try {
            epub.bytesOf(path)
        } catch (_: IOException) {
            // A file too big to read is left out, as one that's missing is.
            null
        }
}
