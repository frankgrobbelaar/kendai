package io.github.frankgrobbelaar.kendai.ui.details

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.github.frankgrobbelaar.kendai.cleanup.CoverPicture
import io.github.frankgrobbelaar.kendai.library.readUpTo
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

/**
 * Pictures picked to be a book's cover: kept as Clean up writes them, a JPEG or a PNG as it is,
 * byte for byte, and any other picture Android draws, such as a HEIC or a WebP, drawn again as a
 * JPEG; and drawn small for the details form.
 */
internal object CoverPictures {
    /**
     * Keeps the picture [read] opens in [folder], as cover.jpg or cover.png, in place of one kept
     * before; null if there's none, it's bigger than a cover needs, or it's no picture Android
     * draws.
     */
    fun keep(read: () -> InputStream?, folder: File): File? {
        val bytes = read()?.use { it.readUpTo(MOST_BYTES + 1) } ?: return null
        if (bytes.size > MOST_BYTES) return null
        val kept =
            if (CoverPicture.isJpeg(bytes) || CoverPicture.isPng(bytes)) bytes
            else jpegOf(bytes) ?: return null
        folder.deleteRecursively()
        folder.mkdirs()
        return File(folder, "cover.${CoverPicture(kept).extension}").apply { writeBytes(kept) }
    }

    /** [picture] drawn small, no smaller than [SMALL] on its shorter side; null if it can't be. */
    fun smallOf(picture: ByteArray): Bitmap? = drawn(picture) { shorter, _ -> shorter / 2 >= SMALL }

    /**
     * [picture], in a format other than JPEG and PNG, drawn again as a JPEG, no more than [LONGEST]
     * pixels on its longer side; null if Android can't draw it.
     */
    private fun jpegOf(picture: ByteArray): ByteArray? {
        val drawn = drawn(picture) { _, longer -> longer > LONGEST } ?: return null
        return ByteArrayOutputStream()
            .also { drawn.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }
            .toByteArray()
            .also { drawn.recycle() }
    }

    /**
     * [picture] drawn, halved for as long as [halve] says, given its shorter and longer side at
     * each size; null if it isn't one.
     */
    private fun drawn(picture: ByteArray, halve: (shorter: Int, longer: Int) -> Boolean): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(picture, 0, picture.size, bounds)
        val shorter = minOf(bounds.outWidth, bounds.outHeight)
        val longer = maxOf(bounds.outWidth, bounds.outHeight)
        if (shorter <= 0) return null
        var sample = 1
        while (halve(shorter / sample, longer / sample)) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(picture, 0, picture.size, options)
    }

    /** The most a cover picture takes, as an e-ink reader's memory is small. */
    private const val MOST_BYTES = 20 * 1024 * 1024
    private const val LONGEST = 2400
    private const val SMALL = 160
    private const val QUALITY = 90
}
