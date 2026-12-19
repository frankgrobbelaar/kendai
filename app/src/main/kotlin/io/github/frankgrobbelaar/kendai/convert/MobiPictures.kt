package io.github.frankgrobbelaar.kendai.convert

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/**
 * Pictures as a MOBI holds them: baseline JPEGs and GIFs, the only kinds every Kindle shows, each
 * small enough for the older readers, which don't take one over [LIMIT] bytes. A KF8 book's take
 * PNGs too, and bigger ones ([fitForKf8]).
 */
internal object MobiPictures {
    /** The most bytes a picture can have: what Amazon's guidelines for Kindle books allow. */
    const val LIMIT = 127 * 1024

    /**
     * The most bytes a KF8 picture is kept at: KF8 takes bigger ones, and this keeps one quick to
     * show on the readers of 2012.
     */
    const val KF8_LIMIT = 256 * 1024

    /**
     * [bytes] as a picture a MOBI can hold: as it is if it's a JPEG or a GIF that's small enough,
     * else drawn again as a JPEG, on white where it was clear, and made smaller until it is. Null
     * if it isn't a picture Android can read.
     */
    fun fit(bytes: ByteArray): ByteArray? {
        val type = pictureTypeOf(bytes) ?: return null
        val plain = type == "image/gif" || type == "image/jpeg" && !JpegLook.needsRedrawing(bytes)
        if (plain && bytes.size <= LIMIT) return bytes
        // A picture that can't be drawn again goes as it is if it's small enough: one the Kindle
        // may not show right is still better than none.
        return jpegWithin(bytes, LIMIT) ?: bytes.takeIf { type == "image/jpeg" && it.size <= LIMIT }
    }

    /**
     * [bytes] as a picture a KF8 book can hold: a JPEG, PNG or GIF as it is if it's no more than
     * [KF8_LIMIT] bytes, else drawn again as a JPEG that is, as [fit] draws them. Null if it isn't
     * a picture Android can read.
     */
    fun fitForKf8(bytes: ByteArray): ByteArray? {
        val type = pictureTypeOf(bytes) ?: return null
        val plain =
            type == "image/gif" ||
                type == "image/png" ||
                type == "image/jpeg" && !JpegLook.needsRedrawing(bytes)
        if (plain && bytes.size <= KF8_LIMIT) return bytes
        return jpegWithin(bytes, KF8_LIMIT)
            ?: bytes.takeIf { type == "image/jpeg" && it.size <= KF8_LIMIT }
    }

    /** A small JPEG of [bytes], for the library's grid; null if it can't be read. */
    fun thumbnail(bytes: ByteArray): ByteArray? =
        decode(bytes, THUMBNAIL_SIDE)?.let { jpeg(onWhite(it), QUALITIES.first()) }

    private fun jpegWithin(bytes: ByteArray, limit: Int): ByteArray? {
        var bitmap = decode(bytes, LONGEST_SIDE)?.let(::onWhite) ?: return null
        while (true) {
            var jpeg = ByteArray(0)
            for (quality in QUALITIES) {
                jpeg = jpeg(bitmap, quality)
                if (jpeg.size <= limit) return jpeg
            }
            // Smaller still, in steps: drawing again loses less than a picture too big to show.
            if (bitmap.width <= SMALLEST_SIDE || bitmap.height <= SMALLEST_SIDE) return jpeg
            val smaller =
                bitmap.scale(
                    (bitmap.width * SHRINK).roundToInt(),
                    (bitmap.height * SHRINK).roundToInt(),
                )
            bitmap.recycle()
            bitmap = smaller
        }
    }

    /** [bytes] drawn at most [longest] pixels on a side, in memory kendai can draw on. */
    private fun decode(bytes: ByteArray, longest: Int): Bitmap? =
        try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) {
                decoder,
                info,
                _ ->
                val side = maxOf(info.size.width, info.size.height)
                if (side > longest) {
                    val scale = longest.toFloat() / side
                    decoder.setTargetSize(
                        (info.size.width * scale).roundToInt().coerceAtLeast(1),
                        (info.size.height * scale).roundToInt().coerceAtLeast(1),
                    )
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } catch (_: IOException) {
            // A picture Android can't read is left out; the book's text is still the book.
            null
        }

    /** [bitmap] with anything clear in it white, as a JPEG has no clear; [bitmap] is let go of. */
    private fun onWhite(bitmap: Bitmap): Bitmap {
        if (!bitmap.hasAlpha()) return bitmap
        val white = createBitmap(bitmap.width, bitmap.height)
        Canvas(white).apply {
            drawColor(Color.WHITE)
            drawBitmap(bitmap, 0f, 0f, null)
        }
        bitmap.recycle()
        return white
    }

    private fun jpeg(bitmap: Bitmap, quality: Int): ByteArray =
        ByteArrayOutputStream()
            .also { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }
            .toByteArray()

    private const val LONGEST_SIDE = 1600
    private const val THUMBNAIL_SIDE = 330
    private const val SMALLEST_SIDE = 64
    private const val SHRINK = 0.75f
    private val QUALITIES = listOf(85, 70, 55, 40)
}
