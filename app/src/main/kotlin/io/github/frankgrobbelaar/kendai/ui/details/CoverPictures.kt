package io.github.frankgrobbelaar.kendai.ui.details

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import androidx.exifinterface.media.ExifInterface
import io.github.frankgrobbelaar.kendai.cleanup.CoverPicture
import io.github.frankgrobbelaar.kendai.library.readUpTo
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer

/** A picture picked to be a book's cover: [Kept] in a file, or [Refused], saying why. */
sealed interface PickedCover {
    data class Kept(val file: File) : PickedCover

    data class Refused(val why: PictureProblem) : PickedCover
}

/**
 * Pictures picked to be a book's cover: kept as Clean up writes them, a JPEG or a PNG that's
 * upright as it is, byte for byte, and any other picture Android draws, such as a phone's HEIC, or
 * one its EXIF turns, drawn again upright as a JPEG; and drawn small, upright, for the details
 * form.
 */
internal object CoverPictures {
    /**
     * Keeps the picture [read] opens in [folder], as cover.jpg or cover.png, in place of one kept
     * before; or says why it's refused: there's none, it's no picture Android draws, or it's bigger
     * than a cover needs.
     */
    fun keep(read: () -> InputStream?, folder: File): PickedCover {
        val bytes =
            read()?.use { it.readUpTo(MOST_BYTES + 1) }
                ?: return PickedCover.Refused(PictureProblem.Unreadable)
        if (bytes.size > MOST_BYTES) return PickedCover.Refused(PictureProblem.TooBig)
        val kept =
            if (keptAsItIs(bytes)) bytes
            else jpegOf(bytes) ?: return PickedCover.Refused(PictureProblem.Unreadable)
        folder.deleteRecursively()
        folder.mkdirs()
        val file = File(folder, "cover.${CoverPicture(kept).extension}").apply { writeBytes(kept) }
        return PickedCover.Kept(file)
    }

    /**
     * [picture] drawn small and upright, no smaller than [SMALL] on its shorter side, if it can be.
     */
    fun smallOf(picture: ByteArray): Bitmap? = drawn(picture) { shorter, _ -> shorter / 2 >= SMALL }

    /**
     * Whether [picture] goes in as it is: a JPEG or a PNG that's upright, its EXIF turning or
     * mirroring it not at all, as a reader that ignores EXIF would show it.
     */
    private fun keptAsItIs(picture: ByteArray): Boolean {
        if (!CoverPicture.isJpeg(picture) && !CoverPicture.isPng(picture)) return false
        val orientation =
            try {
                ExifInterface(picture.inputStream())
                    .getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL,
                    )
            } catch (_: IOException) {
                ExifInterface.ORIENTATION_NORMAL
            }
        return orientation == ExifInterface.ORIENTATION_NORMAL ||
            orientation == ExifInterface.ORIENTATION_UNDEFINED
    }

    /**
     * [picture] drawn again upright as a JPEG, no more than [LONGEST] pixels on its longer side;
     * null if Android can't draw it.
     */
    private fun jpegOf(picture: ByteArray): ByteArray? {
        val drawn = drawn(picture) { _, longer -> longer > LONGEST } ?: return null
        return ByteArrayOutputStream()
            .also { drawn.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }
            .toByteArray()
            .also { drawn.recycle() }
    }

    /**
     * [picture] drawn upright, as its EXIF or its HEIF says to turn it, halved for as long as
     * [halve] says, given its shorter and longer side at each size; null if it isn't one.
     */
    private fun drawn(picture: ByteArray, halve: (shorter: Int, longer: Int) -> Boolean): Bitmap? =
        try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(picture))) {
                decoder,
                info,
                _ ->
                val shorter = minOf(info.size.width, info.size.height)
                val longer = maxOf(info.size.width, info.size.height)
                var sample = 1
                while (shorter / sample > 1 && halve(shorter / sample, longer / sample)) sample *= 2
                decoder.setTargetSampleSize(sample)
                // In memory kendai can read and write, not on the graphics card.
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } catch (_: IOException) {
            null
        }

    /** The most a cover picture takes, as an e-ink reader's memory is small. */
    private const val MOST_BYTES = 20 * 1024 * 1024
    private const val LONGEST = 2400
    private const val SMALL = 160
    private const val QUALITY = 90
}
