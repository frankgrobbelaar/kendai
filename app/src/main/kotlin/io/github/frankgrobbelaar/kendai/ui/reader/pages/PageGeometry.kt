package io.github.frankgrobbelaar.kendai.ui.reader.pages

import io.github.frankgrobbelaar.kendai.books.PageBox
import io.github.frankgrobbelaar.kendai.places.Fit
import io.github.frankgrobbelaar.kendai.places.MAX_ZOOM
import io.github.frankgrobbelaar.kendai.places.PagePlace
import kotlin.math.roundToInt

/**
 * Which pages share the screen: one each, or two side by side after the cover, as a printed book
 * opens. A page wider than it's tall ([wide]), as a comic's double page is, has a spread of its own
 * there, and the pages after it pair up again from the next; one by one, if they're [split], it has
 * two, a half each, read in turn. Spreads and pages are counted from 0.
 */
internal class Spreads(
    val pages: Int,
    val two: Boolean,
    private val wide: Set<Int> = emptySet(),
    split: Boolean = false,
) {
    /** Each spread's pages, and the half of its page it shows if it's one of a wide page's. */
    private val spreads: List<Shown>

    /** The first spread each page is on. */
    private val spreadOf = IntArray(pages.coerceAtLeast(0))

    init {
        val halved = split && !two
        val all = mutableListOf<Shown>()
        var page = 0
        while (page < pages) {
            val last = if (two && page > 0 && pairs(page)) page + 1 else page
            for (each in page..last) spreadOf[each] = all.size
            if (halved && page in wide) {
                Half.entries.forEach { all += Shown(page..page, it) }
            } else {
                all += Shown(page..last, null)
            }
            page = last + 1
        }
        spreads = all
    }

    val count: Int = spreads.size

    /** Whether [page] shares its spread with the page after it, as neither is wide. */
    private fun pairs(page: Int): Boolean = page + 1 < pages && page !in wide && page + 1 !in wide

    /** The spread [page] is in: the first of a wide page's halves. */
    fun indexOf(page: Int): Int = if (pages <= 0) 0 else spreadOf[page.coerceIn(0, pages - 1)]

    /**
     * The spread showing [page]: of a wide page shown a half at a time, the half [words] are on, if
     * they're known, as shares of the page across, in a book read [rightToLeft] or not; else its
     * first.
     */
    fun indexOf(page: Int, words: PageBox?, rightToLeft: Boolean): Int {
        val first = indexOf(page)
        if (words == null || halfOf(first) == null) return first
        val onRight = words.left + words.right > 1f
        return if (onRight == rightToLeft) first else first + 1
    }

    /** The pages of [spread], left to right in a book read that way. */
    fun pagesOf(spread: Int): IntRange = spreads.getOrNull(spread)?.pages ?: spread..spread

    /** The half of a wide page [spread] shows, if it's split; null if its pages show whole. */
    fun halfOf(spread: Int): Half? = spreads.getOrNull(spread)?.half

    /** What tells [spread] apart however the spreads are laid out: its first page, and its half. */
    fun keyOf(spread: Int): Int =
        pagesOf(spread).first * 2 + if (halfOf(spread) == Half.Second) 1 else 0

    /**
     * Whether the pages of [spread] each take half the screen's width: two side by side, or a page
     * alone where they go two by two, as the cover is, unless it's wide.
     */
    fun halves(spread: Int): Boolean {
        val shown = pagesOf(spread)
        return two && (shown.first != shown.last || shown.first !in wide)
    }

    /** A spread: its [pages], and the [half] of its page it shows, if it's one of a wide page's. */
    private class Shown(val pages: IntRange, val half: Half?)

    companion object {
        /** The pages wider than they're tall, of a book whose pages are [aspects] wide to tall. */
        fun wideOf(aspects: List<Float>): Set<Int> =
            aspects.indices.filterTo(HashSet()) { aspects[it] > 1f }
    }
}

/** A half of a wide page split in two: the one read first, or second. */
internal enum class Half {
    First,
    Second,
}

/** Where a list of rows is scrolled to: the row at the top, and how far past its top. */
internal data class Scroll(val row: Int, val offset: Int)

/** The scroll and the pan across after a zoom. */
internal data class Zoomed(val scroll: Scroll, val panX: Float)

/**
 * A PDF's pages down the screen, as they're laid out before any zoom: in rows of one page, or of
 * two side by side as tall as each other, the cover as big as one of them and a wide page as big as
 * both, fitted to the screen's width or so a whole page fits on it. Sizes are in pixels. Zooming
 * scales the rows, the gaps and the room at the sides, but not the room above the first row and
 * below the last.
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
            // pair, unless it's wide.
            val alone = if (spreads.halves(row) && pages.first == pages.last) 2 else 1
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

    /**
     * The scroll and pan at [zoom] that show [words] on [page]: their top a third of the way down
     * the screen, if they're lower, with the page still across the middle of the screen, as the
     * page being read is; and across, their middle in the middle of the screen, as far as the pages
     * pan, unless they're on the screen already at [panX], or a spot with no width, as a link's, at
     * the screen's left, as what's read from it starts there. Without [words], the top of the page.
     */
    fun scrollToSee(page: Int, words: PageBox?, zoom: Float, panX: Float): Zoomed {
        val row = spreads.indexOf(page)
        val tall = heights[row] * zoom
        val below = (words?.top ?: 0f) * tall - height * SEEN_AT
        val offset = below.coerceAtMost(tall - height / 2).coerceAtLeast(0f)
        return Zoomed(Scroll(row, offset.roundToInt()), panToSee(page, words, zoom, panX))
    }

    /**
     * What to keep on the screen of a sentence on [page] at [zoom], drawn in [lines] in reading
     * order: its first line, and as many of those after it as fit on the screen with it, below
     * where words gone to are brought. A sentence that runs on into the next column is followed
     * where it starts, rather than over the page between. Null without lines.
     */
    fun toFollow(page: Int, lines: List<PageBox>, zoom: Float): PageBox? {
        val tall = heights[spreads.indexOf(page)] * zoom
        val wide = pageWidths[page] * zoom
        var seen = lines.firstOrNull() ?: return null
        for (line in lines.drop(1)) {
            val more = seen.union(line)
            val fits =
                (more.bottom - more.top) * tall <= height * (1 - SEEN_AT) &&
                    (more.right - more.left) * wide <= width
            if (!fits) break
            seen = more
        }
        return seen
    }

    /** Whether all of [words] on [page] is on the screen at this scroll, zoom and pan. */
    fun shows(page: Int, words: PageBox, scroll: Scroll, zoom: Float, panX: Float): Boolean {
        val row = spreads.indexOf(page)
        val tall = heights[row] * zoom
        // Where the row's top is on the screen.
        val rowTop = top + starts[row] * zoom - positionOf(scroll, zoom)
        val left = (leftOf(page) + words.left * pageWidths[page]) * zoom
        val right = (leftOf(page) + words.right * pageWidths[page]) * zoom
        val across = left >= panX && right <= panX + width
        return across && rowTop + words.top * tall >= 0 && rowTop + words.bottom * tall <= height
    }

    private fun panToSee(page: Int, words: PageBox?, zoom: Float, panX: Float): Float {
        if (words == null) return panX
        val left = (leftOf(page) + words.left * pageWidths[page]) * zoom
        val right = (leftOf(page) + words.right * pageWidths[page]) * zoom
        // A spot with no width, as a link's, goes to the screen's left, as what's read from it
        // starts there.
        val spot = words.left == words.right
        if (!spot && left >= panX && right <= panX + width) return panX
        val pan = if (spot) left else (left + right) / 2 - width / 2
        return pan.coerceIn(0f, maxPan(zoom))
    }

    /** How far across the screen [page] starts, before zooming: a row's pages are in its middle. */
    private fun leftOf(page: Int): Float {
        val pages = spreads.pagesOf(spreads.indexOf(page))
        val across = pages.sumOf { pageWidths[it].toDouble() }.toFloat()
        val before = (pages.first until page).sumOf { pageWidths[it].toDouble() }.toFloat()
        return (width - across) / 2 + before
    }

    /** Where the screen is in the book at this scroll, zoom and pan. */
    fun placeAt(scroll: Scroll, zoom: Float, panX: Float): PagePlace {
        val at = rowAt(positionOf(scroll, zoom), zoom)
        val y = (at.offset / (heights[at.row] * zoom)).coerceIn(0f, 1f)
        val x = (panX / (width * zoom)).coerceIn(0f, 1f)
        return PagePlace(page = spreads.pagesOf(at.row).first, zoom = zoom, x = x, y = y)
    }

    /**
     * The row being read at this scroll: the first at the top of the book, and the last at its end,
     * once the first is out of sight, as short rows such as slides' never reach the middle of the
     * screen there; elsewhere, the one across the middle of the screen.
     */
    fun rowBeingRead(scroll: Scroll, zoom: Float): Int {
        val position = positionOf(scroll, zoom)
        return when {
            position <= 0f -> 0
            scroll.row > 0 && endShows(scroll, zoom) -> rows - 1
            else -> rowAt((position + height / 2 - top).coerceAtLeast(0f), zoom).row
        }
    }

    /**
     * The height [row] is laid out at [zoom], in whole pixels, with the gap below it but the last
     * one's: the scroll's end is reckoned from these.
     */
    fun laidOutHeight(row: Int, zoom: Float): Int =
        (heights[row] * zoom).roundToInt() + if (row == rows - 1) 0 else gapAt(zoom).roundToInt()

    /**
     * Whether the end of the rows and the room below them are on the screen at this scroll, as at
     * the furthest it goes. It's reckoned from the rows as they're laid out, in whole pixels, as
     * the list scrolls by them, and from the scroll rather than the list's own say, which lags a
     * frame behind a scroll that's asked for.
     */
    private fun endShows(scroll: Scroll, zoom: Float): Boolean {
        var below = top - scroll.offset + bottom
        for (row in scroll.row until rows) {
            below += laidOutHeight(row, zoom)
            if (below > height + END_SLACK) return false
        }
        return true
    }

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

/** The pixels the room kept above and below the rows can be out by, rounded as it's laid out. */
private const val END_SLACK = 2

/** How far down the screen words gone to are brought, as a share of the screen. */
private const val SEEN_AT = 1 / 3f

/**
 * The tallest a zoomed row is laid out, in pixels: Compose lays out nothing taller than 65,534
 * pixels once it's more than 8,190 wide, as the zoomed pages are.
 */
private const val MOST_PIXELS = 60_000f
