package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.Scrollable2DState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import io.github.frankgrobbelaar.kendai.books.PageBox
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.ui.reader.PageTurn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * A PDF's pages scrolling down the screen, zoomed and panned: where they are, kept across a new
 * layout, as when the phone turns, or the fit or the number of pages side by side changes, for the
 * book's opening they're made in ([opened]).
 */
@Stable
internal class ScrollingPagesState(
    start: PagePlace,
    private val opened: Long,
    private val scope: CoroutineScope,
) : PageMover, Zoomable {
    val list = LazyListState()

    /** One drag both scrolls and pans, so a zoomed-in page can be moved any way at once. */
    val drag = Scrollable2DState { delta ->
        Offset(-panBy(-delta.x), -list.dispatchRawDelta(-delta.y))
    }

    override var zoom by mutableFloatStateOf(1f)
        private set

    override var touching by mutableStateOf(false)

    /** How many double taps' zooms are under way, which following the voice waits for. */
    private var zooms by mutableIntStateOf(0)

    var panX by mutableFloatStateOf(0f)
        private set

    private var column: PageColumn? = null

    /** Where to go once the pages are laid out; after that, the place is the list's. */
    private var pending: PagePlace? = start

    /**
     * The page being read as the pages were laid out anew, or the one a jump went to, while the row
     * it's in is where the screen is: a page shown alone that came to be shown with the one beside
     * it is still the reader's, as is the second of a row a jump went to, though a row of two says
     * it's at its first.
     */
    private var reading: Int? = null

    /** Where the screen is in the book. */
    fun place(): PagePlace? = pending ?: column?.let(::placeIn)

    /** Where the screen is in the book, as [column] lays its pages out. */
    private fun placeIn(column: PageColumn): PagePlace {
        val at =
            column.placeAt(
                Scroll(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset),
                zoom,
                panX,
            )
        val row = column.spreads.pagesOf(column.spreads.indexOf(at.page))
        reading = reading?.takeIf { it in row }
        return reading?.let { at.copy(page = it) } ?: at
    }

    /**
     * The pages being read, one or two side by side: those across the middle of the screen, or the
     * last at the end of the book, so they count as read, and a book left there offers to start
     * again.
     */
    fun showing(): IntRange? = column?.let { column ->
        val row =
            column.rowBeingRead(
                Scroll(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset),
                zoom,
            )
        column.spreads.pagesOf(row)
    }

    override fun onScreen(): IntRange? {
        val column = column ?: return null
        val rows = list.layoutInfo.visibleItemsInfo.map { it.index }
        if (rows.isEmpty()) return null
        return column.spreads.pagesOf(rows.min()).first..column.spreads.pagesOf(rows.max()).last
    }

    /**
     * Lays the pages out as [next] has them, at the same place in the book, as they become part of
     * the screen.
     */
    fun layOut(next: PageColumn) {
        val place = Snapshot.withoutReadObservation { place() } ?: return
        column = next
        pending = null
        reading = place.page
        show(place, next)
    }

    override fun goTo(place: PagePlace) {
        val column = column ?: return
        reading = place.page
        show(place, column)
    }

    /** Shows [place] in the pages as [column] lays them out. */
    private fun show(place: PagePlace, column: PageColumn) {
        zoom = place.zoom.coerceIn(1f, column.maxZoom)
        panX = (place.x * column.width * zoom).coerceIn(0f, column.maxPan(zoom))
        val scroll = column.scrollTo(place, zoom)
        list.requestScrollToItem(scroll.row, scroll.offset)
    }

    override fun zoomBy(factor: Float, focus: Offset) {
        zoomTo(zoom * factor, focus)
    }

    override fun zoomAtMiddle() {
        val column = column ?: return
        toggleZoom(Offset(column.width / 2, column.height / 2))
    }

    override fun toggleZoom(focus: Offset) {
        val most = column?.maxZoom ?: return
        val from = zoom
        val to = if (from > ZOOMED) 1f else minOf(DOUBLE_TAP_ZOOM, most)
        // Counted from the tap, before the zoom's first frame, for following to wait from then.
        zooms++
        scope
            .launch { animate(from, to) { value, _ -> zoomTo(value, focus) } }
            .invokeOnCompletion {
                zooms--
            }
    }

    private fun zoomTo(target: Float, focus: Offset) {
        val column = column ?: return
        val to = target.coerceIn(1f, column.maxZoom)
        if (to == zoom) return
        val scroll = Scroll(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        val zoomed = column.zoomed(scroll, panX, zoom, to, focus.x, focus.y)
        zoom = to
        panX = zoomed.panX
        list.requestScrollToItem(zoomed.scroll.row, zoomed.scroll.offset)
    }

    /** Pans across by [delta], as far as the pages go; how far they went. */
    fun panBy(delta: Float): Float {
        val column = column ?: return 0f
        val before = panX
        panX = (panX + delta).coerceIn(0f, column.maxPan(zoom))
        return panX - before
    }

    /** Most of a screen down or up: a page turn, with a little of the last screen still there. */
    override fun turn(turn: PageTurn) {
        val column = column ?: return
        val down = turn == PageTurn.Forward || turn == PageTurn.Right
        val by = column.height * TURN * if (down) 1 else -1
        scope.launch { list.animateScrollBy(by) }
    }

    override fun goTo(page: Int, words: PageBox?) {
        val column = column
        // Before the pages are laid out, they're laid out there.
        if (column == null) {
            pending = PagePlace(page)
            return
        }
        reading = page
        val seen = column.scrollToSee(page, words, zoom, panX)
        panX = seen.panX
        list.requestScrollToItem(seen.scroll.row, seen.scroll.offset)
    }

    /**
     * Scrolls to the sentence in [lines] on [page], unless as much of it as fits on the screen
     * ([PageColumn.toFollow]) is on it, bringing its top a third of the way down; or to the top of
     * the page, if it isn't on the screen at all, when where the sentence is on it isn't known. A
     * finger on the pages, a fling, a double tap's zoom or a turn's scroll finishes first.
     */
    override suspend fun follow(page: Int, lines: List<PageBox>) {
        snapshotFlow { drag.isScrollInProgress || list.isScrollInProgress || touching || zooms > 0 }
            .first { !it }
        val column = column ?: return goTo(page)
        val sentence = column.toFollow(page, lines, zoom)
        val scroll = Scroll(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        val seen =
            if (sentence == null) onScreen()?.contains(page) == true
            else column.shows(page, sentence, scroll, zoom, panX)
        if (!seen) goTo(page, sentence)
    }

    companion object {
        /**
         * Keeps the place across a new activity, as when the phone turns. The pages made anew for
         * another opening of the book, [opened] once Android stopped kendai in the background, go
         * to its [start] instead, where the voice can have read on to meanwhile.
         */
        fun saver(start: PagePlace, opened: Long, scope: CoroutineScope) =
            Saver<ScrollingPagesState, List<Any>>(
                save = { state ->
                    state.place()?.let { listOf(state.opened, it.page, it.zoom, it.x, it.y) }
                },
                restore = { saved ->
                    val place =
                        PagePlace(
                            page = saved[1] as Int,
                            zoom = saved[2] as Float,
                            x = saved[3] as Float,
                            y = saved[4] as Float,
                        )
                    ScrollingPagesState(if (saved[0] == opened) place else start, opened, scope)
                },
            )

        /** How far a page turn scrolls, as a share of the screen. */
        private const val TURN = 0.9f
        private const val ZOOMED = 1.01f
        private const val DOUBLE_TAP_ZOOM = 2.5f
    }
}

@Composable
internal fun rememberScrollingPagesState(start: PagePlace, opened: Long): ScrollingPagesState {
    val scope = rememberCoroutineScope()
    return rememberSaveable(saver = ScrollingPagesState.saver(start, opened, scope)) {
        ScrollingPagesState(start, opened, scope)
    }
}
