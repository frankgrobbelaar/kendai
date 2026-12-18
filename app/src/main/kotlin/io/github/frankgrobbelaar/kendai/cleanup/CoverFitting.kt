package io.github.frankgrobbelaar.kendai.cleanup

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import androidx.core.graphics.createBitmap
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/**
 * [picture], a JPEG or a PNG picked to be an EPUB's or an FB2's cover, upright as `CoverPictures`
 * keeps it, as it's written into the book: as it is up to [LONGEST_COVER] pixels on its long side,
 * so a cover's never made worse for nothing, or else drawn again that long, [decode]d straight to
 * that size, so a big picture never takes its own size in memory. One Android can't decode, or that
 * there isn't the memory for even so, goes as it is.
 */
internal fun fittedCover(
    picture: ByteArray,
    decode: (ByteArray) -> Bitmap = ::decodedLongest,
): ByteArray {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(picture, 0, picture.size, bounds)
    if (maxOf(bounds.outWidth, bounds.outHeight) <= LONGEST_COVER) return picture
    return try {
        jpegOf(decode(picture))
    } catch (_: IOException) {
        picture
    } catch (_: OutOfMemoryError) {
        picture
    }
}

/** [picture] decoded [LONGEST_COVER] pixels long, in memory kendai can draw on. */
internal fun decodedLongest(picture: ByteArray): Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(picture))) {
        decoder,
        info,
        _ ->
        val scale = LONGEST_COVER.toFloat() / maxOf(info.size.width, info.size.height)
        decoder.setTargetSize(
            (info.size.width * scale).roundToInt().coerceAtLeast(1),
            (info.size.height * scale).roundToInt().coerceAtLeast(1),
        )
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }

/**
 * [decoded] as a JPEG at [JPEG_QUALITY], anything transparent on white, as a JPEG has no
 * transparency; let go of once it's written.
 */
private fun jpegOf(decoded: Bitmap): ByteArray {
    val opaque =
        if (!decoded.hasAlpha()) {
            decoded
        } else {
            createBitmap(decoded.width, decoded.height).also { white ->
                Canvas(white).apply {
                    drawColor(Color.WHITE)
                    drawBitmap(decoded, 0f, 0f, null)
                }
                decoded.recycle()
            }
        }
    val jpeg = ByteArrayOutputStream()
    opaque.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, jpeg)
    opaque.recycle()
    return jpeg.toByteArray()
}

/** The longest a cover drawn again for a book is, on its long side, in pixels. */
internal const val LONGEST_COVER = 2400
