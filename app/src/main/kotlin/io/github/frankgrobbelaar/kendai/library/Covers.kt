package io.github.frankgrobbelaar.kendai.library

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Where covers are kept, each a small JPEG: a book's own, named by its fingerprint, and those the
 * user gave books in kendai ([Edits]), each named by its book's fingerprint and when it was kept,
 * with the picture as it was picked, if it was one, to be written into the book's file later.
 */
class Covers(private val folder: File) {
    /** The cover called [name]: a book's own, by its fingerprint, or one kept in kendai. */
    fun fileOf(name: String): File = File(folder, "$name.jpg")

    /** The picture the cover called [name] was picked as, if it was kept ([keepPicked]). */
    fun pickedOf(name: String): File = File(folder, "$name.picked")

    /**
     * Keeps [picture] as it was picked for the cover called [name], as Clean up would write it into
     * the book. Written aside first, and synced, so a half-written one is never written into a
     * book, even after the power goes. Throws an [IOException] if it can't be kept, as when the
     * device is full, and nothing of it stays.
     */
    fun keepPicked(name: String, picture: ByteArray) {
        folder.mkdirs()
        val partial = File(folder, "$name.picked.part")
        try {
            FileOutputStream(partial).use {
                it.write(picture)
                it.fd.sync()
            }
            if (!partial.renameTo(pickedOf(name))) {
                throw IOException("The picture picked couldn't be kept")
            }
        } finally {
            // Gone once it's kept: this clears what's left of one that couldn't be.
            partial.delete()
        }
    }

    /**
     * Whether the picture the cover called [name] was picked as is kept ([keepPicked]), and decodes
     * whole, so it can be written into a book: one cut short isn't. Decoded by [ImageDecoder],
     * which fails on a picture cut short, where [BitmapFactory] fills in the rest.
     */
    fun hasWholePicked(name: String): Boolean {
        val file = pickedOf(name)
        if (!file.isFile) return false
        return try {
            val source = ImageDecoder.createSource(ByteBuffer.wrap(file.readBytes()))
            ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                    decoder.setTargetSampleSize(CHECK_SAMPLE)
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
                .recycle()
            true
        } catch (_: IOException) {
            false
        }
    }

    /**
     * Keeps [picture], in any format Android decodes, as the cover called [name], made small. False
     * if it isn't a picture. Written aside first, so a half-written cover is never shown.
     */
    fun keep(name: String, picture: ByteArray): Boolean {
        val small = smallOf(picture) ?: return false
        folder.mkdirs()
        val partial = File(folder, "$name.part")
        val written =
            try {
                partial.outputStream().use {
                    small.compress(Bitmap.CompressFormat.JPEG, QUALITY, it)
                }
            } finally {
                // Its memory goes as soon as it's written, rather than whenever it's collected.
                small.recycle()
            }
        if (!written) partial.delete()
        return written && partial.renameTo(fileOf(name))
    }

    /**
     * Deletes the cover called [name], which nothing shows any more, with the picture it was picked
     * as, and what's left of either written aside; and anything here left half-written long ago, as
     * when the power went as it was written. One that can't be deleted is left where nothing shows
     * it.
     */
    fun forget(name: String) {
        fileOf(name).delete()
        pickedOf(name).delete()
        File(folder, "$name.part").delete()
        File(folder, "$name.picked.part").delete()
        val stale = System.currentTimeMillis() - STALE_MILLIS
        folder
            .listFiles { file -> file.name.endsWith(".part") && file.lastModified() < stale }
            ?.forEach { it.delete() }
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
        return BitmapFactory.decodeByteArray(picture, 0, picture.size, options)?.let {
            uprightAndSmall(it, degrees, mirrored = exif?.isFlipped == true)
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
     * says, and made at most [HEIGHT] tall, drawn once; [decoded] is let go if it's drawn again.
     */
    private fun uprightAndSmall(decoded: Bitmap, degrees: Int, mirrored: Boolean): Bitmap {
        val height = if (degrees % HALF_TURN == 0) decoded.height else decoded.width
        val scale = minOf(1f, HEIGHT.toFloat() / height)
        val drawing =
            Matrix().apply {
                if (mirrored) setScale(-1f, 1f)
                postRotate(degrees.toFloat())
                postScale(scale, scale)
            }
        if (drawing.isIdentity) return decoded
        val drawn = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, drawing, true)
        if (drawn !== decoded) decoded.recycle()
        return drawn
    }

    private companion object {
        const val HEIGHT = 720
        const val LONGEST = 4096
        const val QUALITY = 85
        const val HALF_TURN = 180

        /** How small a picture picked is decoded to check it's whole: an eighth of each side. */
        const val CHECK_SAMPLE = 8

        /** How long ago a file written aside was last written to, to be left half-written. */
        const val STALE_MILLIS = 60 * 60_000L
    }
}
