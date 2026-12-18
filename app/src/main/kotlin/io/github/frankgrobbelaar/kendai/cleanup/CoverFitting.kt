package io.github.frankgrobbelaar.kendai.cleanup

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import androidx.core.graphics.createBitmap
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/**
 * [picture], a JPEG or a PNG picked to be an EPUB's or an FB2's cover, upright as `CoverPictures`
 * keeps it, as it's written into the book: as it is up to [LONGEST_COVER] pixels on its long side,
 * so a cover's never made worse for nothing, or else drawn again. One Android can't decode goes as
 * it is.
 */
internal fun fittedCover(picture: ByteArray): ByteArray {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(picture, 0, picture.size, bounds)
    val longest = maxOf(bounds.outWidth, bounds.outHeight)
    return if (longest <= LONGEST_COVER) picture else drawnAgain(picture, longest) ?: picture
}

/**
 * [picture], [longest] pixels on its long side, drawn again [LONGEST_COVER] long, anything
 * transparent on white, as a JPEG at [JPEG_QUALITY]; or null if Android can't decode it.
 */
private fun drawnAgain(picture: ByteArray, longest: Int): ByteArray? {
    // Halved as it's decoded, as far as it stays as long, to spare memory.
    var sample = 1
    while (longest / (sample * 2) >= LONGEST_COVER) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    val decoded = BitmapFactory.decodeByteArray(picture, 0, picture.size, options) ?: return null
    val scale = LONGEST_COVER.toFloat() / maxOf(decoded.width, decoded.height)
    val width = (decoded.width * scale).roundToInt().coerceAtLeast(1)
    val height = (decoded.height * scale).roundToInt().coerceAtLeast(1)
    val fitted = createBitmap(width, height)
    Canvas(fitted).apply {
        drawColor(Color.WHITE)
        drawBitmap(decoded, null, Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
    }
    decoded.recycle()
    val jpeg = ByteArrayOutputStream()
    fitted.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, jpeg)
    fitted.recycle()
    return jpeg.toByteArray()
}

/** The longest a cover drawn again for a book is, on its long side, in pixels. */
internal const val LONGEST_COVER = 2400
