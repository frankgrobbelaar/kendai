package io.github.frankgrobbelaar.kendai.ui.reader.pages

import io.github.frankgrobbelaar.kendai.places.Fit
import io.github.frankgrobbelaar.kendai.places.MAX_ZOOM
import io.github.frankgrobbelaar.kendai.places.PagePlace
import kotlin.math.roundToInt

/**
 * Which pages share the screen: one each, or two side by side after the cover, as a printed book
 * opens. Spreads and pages are counted from 0.
 */
internal class Spreads(val pages: Int, val two: Boolean) {
    val count: Int =
        when {
            pages <= 0 -> 0
            two -> 1 + pages / 2
            else -> pages
        }

    /** The spread [page] is in. */
    fun indexOf(page: Int): Int =
        (if (two) (page + 1) / 2 else page).coerceIn(0, (count - 1).coerceAtLeast(0))

    /** The pages of [spread], left to right in a book read that way. */
    fun pagesOf(spread: Int): IntRange =
        when {
            !two -> spread..spread
            spread == 0 -> 0..0
            else -> (2 * spread - 1)..minOf(2 * spread, pages - 1)
        }
}

/** Where a list of rows is scrolled to: the row at the top, and how far past its top. */
internal data class Scroll(val row: Int, val offset: Int)

/** The scroll and the pan across after a zoom. */
internal data class Zoomed(val scroll: Scroll, val panX: Float)

/**
 * A PDF's pages down the screen, as they're laid out before any zoom: in rows of one page, or of
 * two side by side as tall as each other, the cover as big as one of them, fitted to the screen's
 * width or so a whole page fits on it. Sizes are in pixels. Zooming scales the rows, the gaps and
 * the room at the sides, but not the room above the first row and below the last.
 */
internal class PageColumn(
    /** Each page's width over its height. */
    aspects: List<Float>,
    val spreads: Spreads,
    fit: Fit,
    /** The screen's size, where the pages are shown. */
    val width: Float,
    val height: Float,
    /** The room at either side of a row, before zooming. */
    side: Float,
    /** The room between rows, before zooming. */
    private val gap: Float,
    /** The room above the first row. */
    val top: Float,
    /** The room below the last row. */
    val bottom: Float,
) {
    val rows: Int = spreads.count
    private val heights = FloatArray(rows)
    private val pageWidths = FloatArray(aspects.size)

    /** Where each row starts, below where the first one does, before zooming; then the end. */
    private val starts = FloatArray(rows + 1)

    init {
        val across = (width - 2 * side).coerceAtLeast(1f)
        val down = (height - top - gap).coerceAtLeast(1f)
        for (row in 0 until rows) {
            val pages = spreads.pagesOf(row)
            // A page alone where pages go two by two, as the cover does, is as big as one of a
            // pair.
            val alone = if (spreads.two && pages.first == pages.last) 2 else 1
            val shape = pages.sumOf { aspects[it].toDouble() }.toFloat() * alone
            val byWidth = across / shape
            val rowHeight = if (fit == Fit.Page) minOf(byWidth, down) else byWidth
            heights[row] = rowHeight
            for (page in pages) pageWidths[page] = rowHeight * aspects[page]
            starts[row + 1] = starts[row] + rowHeight + gap
        }
    }

    /**
     * The most the pages zoom in: five times, or less where a row would grow taller than a layout
     * can be, as a very tall page fitted to the width would.
     */
    val maxZoom: Float = (MOST_PIXELS / (heights.maxOrNull() ?: 1f)).coerceIn(1f, MAX_ZOOM)

    /** The height of [row], before zooming. */
    fun rowHeight(row: Int): Float = heights[row]

    /** The width of [page], before zooming. */
    fun pageWidth(page: Int): Float = pageWidths[page]

    /** The room between rows at [zoom]. */
    fun gapAt(zoom: Float): Float = gap * zoom

    /** How far the pages can pan across at [zoom]: as far as they're wider than the screen. */
    fun maxPan(zoom: Float): Float = width * (zoom - 1f)

    /** The scroll at [zoom] that has [place]'s spot on its page at the top of the screen. */
    fun scrollTo(place: PagePlace, zoom: Float): Scroll {
        val row = spreads.indexOf(place.page)
        return Scroll(row, (place.y * heights[row] * zoom).roundToInt())
    }

    /** Where the screen is in the book at this scroll, zoom and pan. */
    fun placeAt(scroll: Scroll, zoom: Float, panX: Float): PagePlace {
        val at = rowAt(positionOf(scroll, zoom), zoom)
        val y = (at.offset / (heights[at.row] * zoom)).coerceIn(0f, 1f)
        val x = (panX / (width * zoom)).coerceIn(0f, 1f)
        return PagePlace(page = spreads.pagesOf(at.row).first, zoom = zoom, x = x, y = y)
    }

    /** The row across the middle of the screen at this scroll: the one being read. */
    fun rowInMiddle(scroll: Scroll, zoom: Float): Int =
        rowAt((positionOf(scroll, zoom) + height / 2 - top).coerceAtLeast(0f), zoom).row

    /**
     * The scroll and pan after zooming in or out from [from] to [to] about the point ([focusX],
     * [focusY]) on the screen, so that what's under it stays there, as far as the pages allow.
     */
    fun zoomed(
        scroll: Scroll,
        panX: Float,
        from: Float,
        to: Float,
        focusX: Float,
        focusY: Float,
    ): Zoomed {
        val ratio = to / from
        val under = positionOf(scroll, from) + focusY - top
        val position = (under * ratio - focusY + top).coerceIn(0f, maxScroll(to))
        val pan = ((panX + focusX) * ratio - focusX).coerceIn(0f, maxPan(to))
        return Zoomed(rowAt(position, to), pan)
    }

    /** How far down the rows a scroll is, at [zoom]. */
    private fun positionOf(scroll: Scroll, zoom: Float): Float =
        starts[scroll.row] * zoom + scroll.offset

    /** The furthest the rows scroll at [zoom], with the last one's end at the screen's foot. */
    private fun maxScroll(zoom: Float): Float =
        (top + (starts[rows] - gap) * zoom + bottom - height).coerceAtLeast(0f)

    /** The scroll that's [position] down the rows at [zoom]: the row there, and how far into it. */
    private fun rowAt(position: Float, zoom: Float): Scroll {
        val unzoomed = position / zoom
        val found = starts.binarySearch(unzoomed, toIndex = rows)
        val row = (if (found >= 0) found else -found - 2).coerceIn(0, rows - 1)
        return Scroll(row, (position - starts[row] * zoom).roundToInt().coerceAtLeast(0))
    }
}

/**
 * The tallest a zoomed row is laid out, in pixels: Compose lays out nothing taller than 65,534
 * pixels once it's more than 8,190 wide, as the zoomed pages are.
 */
private const val MOST_PIXELS = 60_000f
