package io.github.frankgrobbelaar.kendai.library

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.core.graphics.scale
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.IOException

/**
 * Where covers are kept, each a small JPEG: a book's own, named by its fingerprint, and those the
 * user gave books in kendai ([Edits]), each named by its book's fingerprint and when it was kept.
 */
class Covers(private val folder: File) {
    /** The cover called [name]: a book's own, by its fingerprint, or one kept in kendai. */
    fun fileOf(name: String): File = File(folder, "$name.jpg")

    /**
     * Keeps [picture], in any format Android decodes, as the cover called [name], made small. False
     * if it isn't a picture. Written aside first, so a half-written cover is never shown.
     */
    fun keep(name: String, picture: ByteArray): Boolean {
        val small = smallOf(picture) ?: return false
        folder.mkdirs()
        val partial = File(folder, "$name.part")
        val written =
            partial.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }
        if (!written) partial.delete()
        return written && partial.renameTo(fileOf(name))
    }

    /**
     * Deletes the cover called [name], which nothing shows any more. One that can't be deleted is
     * left where nothing shows it.
     */
    fun forget(name: String) {
        fileOf(name).delete()
    }

    /**
     * [picture] decoded upright, as its EXIF says to turn it, at most [HEIGHT] tall; or null if it
     * isn't a picture.
     */
    private fun smallOf(picture: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(picture, 0, picture.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val exif = exifOf(picture)
        val degrees = exif?.rotationDegrees ?: 0
        // Its height once it's upright.
        val height = if (degrees % HALF_TURN == 0) bounds.outHeight else bounds.outWidth
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        val options = BitmapFactory.Options().apply { inSampleSize = sampleFor(height, longest) }
        val mirrored = exif?.isFlipped == true
        return BitmapFactory.decodeByteArray(picture, 0, picture.size, options)
            ?.let { upright(it, degrees, mirrored) }
            ?.let {
                if (it.height > HEIGHT)
                    it.scale((it.width * HEIGHT / it.height).coerceAtLeast(1), HEIGHT)
                else it
            }
    }

    /**
     * The largest halving that keeps a picture [height] tall, once it's upright, at least [HEIGHT]
     * tall, and its [longest] side within [LONGEST].
     */
    private fun sampleFor(height: Int, longest: Int): Int {
        var sample = 1
        while (height / (sample * 2) >= HEIGHT || longest / sample > LONGEST) sample *= 2
        return sample
    }

    /** [picture]'s EXIF, which says how to turn it upright; none if it has none to read. */
    private fun exifOf(picture: ByteArray): ExifInterface? =
        try {
            ExifInterface(picture.inputStream())
        } catch (_: IOException) {
            null
        }

    /**
     * [decoded] [mirrored] left to right, if it's to be, then turned [degrees] clockwise, as EXIF
     * says.
     */
    private fun upright(decoded: Bitmap, degrees: Int, mirrored: Boolean): Bitmap {
        if (degrees == 0 && !mirrored) return decoded
        val turn =
            Matrix().apply {
                if (mirrored) setScale(-1f, 1f)
                postRotate(degrees.toFloat())
            }
        return Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, turn, true)
    }

    private companion object {
        const val HEIGHT = 720
        const val LONGEST = 4096
        const val QUALITY = 85
        const val HALF_TURN = 180
    }
}
