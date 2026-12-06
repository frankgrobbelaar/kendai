package io.github.frankgrobbelaar.kendai.books

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.core.graphics.createBitmap
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A line of a PDF's outline: its title, how deep it sits, and the page it goes to. */
data class OutlineEntry(val title: String, val depth: Int, val page: Int)

/**
 * A book made of fixed pages: a PDF's, or the pictures of a comic. Pages are counted from 0. Each
 * page is drawn to a size the reader asks for, whole, or only the part of it on the screen while
 * it's zoomed in.
 */
interface PagedBook {
    /** The title the book gives itself, if it does. */
    val title: String?

    val pageCount: Int

    /**
     * Each page's width over its height, where the book knows them before a page is drawn, as a PDF
     * does; null for a comic, whose pictures are only measured as they're read.
     */
    val aspects: List<Float>?

    /** The book's own contents, as a PDF's outline gives them; empty if it has none. */
    val outline: List<OutlineEntry>

    /** Whether the book says it's read right to left, as manga do; null if it doesn't say. */
    val rightToLeft: Boolean?

    /**
     * Page [index], as big as fits in [maxWidth] by [maxHeight] pixels while keeping its shape;
     * null once the book is closed.
     */
    suspend fun page(index: Int, maxWidth: Int, maxHeight: Int): Bitmap?

    /**
     * The [part] of page [index] drawn as if the whole page were [width] by [height] pixels, for
     * the sharp part of a zoomed-in page; null once the book is closed.
     */
    suspend fun part(index: Int, width: Int, height: Int, part: Rect): Bitmap?

    /**
     * Closes the book once whatever is being drawn has been. It closes even if whatever asked is
     * cancelled meanwhile, as a reader left while the book was opening is.
     */
    suspend fun close()
}

/** The size of a page [aspect] wide for each unit of height, as big as fits in the box given. */
internal fun fitted(aspect: Float, maxWidth: Int, maxHeight: Int): Pair<Int, Int> {
    val byWidth = (maxWidth / aspect).toInt()
    return if (byWidth <= maxHeight) {
        maxWidth.coerceAtLeast(1) to byWidth.coerceAtLeast(1)
    } else {
        (maxHeight * aspect).toInt().coerceAtLeast(1) to maxHeight.coerceAtLeast(1)
    }
}

/**
 * How big to draw the picture of a page shown [width] by [height] pixels: as big, or smaller where
 * that would be more than a picture kendai keeps, as a very tall page fitted to a window's width
 * is. The reader stretches a smaller picture to the page's size and draws the part in view sharp.
 */
internal fun drawnSize(width: Int, height: Int): Pair<Int, Int> {
    val scale =
        minOf(
            1.0,
            MAX_SIDE.toDouble() / maxOf(width, height),
            sqrt(MAX_PIXELS / (width.toDouble() * height)),
        )
    if (scale >= 1.0) return width to height
    fun scaled(side: Int) = (side * scale).roundToInt().coerceIn(1, MAX_SIDE)
    return scaled(width) to scaled(height)
}

/** A blank bitmap for a page, refusing sizes [drawnSize] never gives. */
internal fun pageBitmap(width: Int, height: Int): Bitmap {
    require(width in 1..MAX_SIDE && height in 1..MAX_SIDE) { "A page of $width × $height" }
    return createBitmap(width, height)
}

/** The longest side of a page's picture, in pixels: well past a tablet's screen. */
internal const val MAX_SIDE = 8_192

/** The most pixels in a page's picture, 32 MB of them: more than a big tablet's screen. */
private const val MAX_PIXELS = 8.0 * 1024 * 1024
