package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.compose.animation.core.animate
import androidx.compose.foundation.pager.PagerState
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
import androidx.compose.ui.unit.IntSize
import io.github.frankgrobbelaar.kendai.books.PageBox
import io.github.frankgrobbelaar.kendai.places.MAX_ZOOM
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.ui.reader.PageTurn
import io.github.frankgrobbelaar.kendai.ui.reader.isForward
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Pages turned one spread at a time, as comics are, and PDFs in e-ink: which spread is shown, and
 * how far it's zoomed into where, for the book's opening they're made in ([opened]). Only the
 * spread being read zooms; turning shows the next whole.
 */
@Stable
internal class TurningPagesState(
    start: Int,
    private val opened: Long,
    private val scope: CoroutineScope,
) : PageMover, Zoomable {
    /**
     * The spreads, once they're known: state, so the pager's count of them, which it reads as it
     * lays out the spreads either side of the one shown, follows them as they're laid out anew.
     */
    private var spreads: Spreads? by mutableStateOf(null)
    val pager = PagerState(currentPage = 0) { spreads?.count ?: 0 }

    /** Turns go across the screen the other way for a book read right to left. */
    var rightToLeft = false

    /** E-ink shows each page at once, without sliding or zooming smoothly. */
    var eink = false

    override var zoom by mutableFloatStateOf(1f)
        private set

    /** How far the zoomed spread is moved, which keeps it covering its box. */
    var offset by mutableStateOf(Offset.Zero)
        private set

    override var touching by mutableStateOf(false)

    /** How many double taps' zooms are under way, which following the voice waits for. */
    private var zooms by mutableIntStateOf(0)

    /** The size of a spread on the screen. */
    var box = IntSize.Zero

    /** The page to show once the spreads are known; after that, the pager's. */
    private var pending: Int? = start

    /**
     * The page being read as the spreads were laid out anew, or the one a jump went to, while the
     * spread it's in is shown: a page shown alone that came to be shown with the one beside it is
     * still the reader's, as is the second of two a jump went to.
     */
    private var reading: Int? = null

    /**
     * The page being read, counting from 0: the first of the spread shown, or the other of its two,
     * if that's the one the reader was on as the spreads were laid out anew, or a jump went to.
     */
    fun page(): Int? =
        pending
            ?: spreads?.pagesOf(pager.currentPage)?.let { shown ->
                reading?.takeIf { it in shown } ?: shown.first
            }

    /** Shows the pages in [next] spreads, at the same page, as they become part of the screen. */
    fun layOut(next: Spreads) {
        val page = Snapshot.withoutReadObservation { page() } ?: return
        spreads = next
        pending = null
        reading = page
        pager.requestScrollToPage(next.indexOf(page))
    }

    /**
     * Where the reader is as the pages [shown] are turned to: on the one of them they were on as
     * the spreads were laid out anew, or else on the first.
     */
    fun placeAmong(shown: IntRange): PagePlace {
        reading = reading?.takeIf { it in shown }
        return PagePlace(page = reading ?: shown.first)
    }

    override fun turn(turn: PageTurn) {
        val target = pager.currentPage + if (turn.isForward(rightToLeft)) 1 else -1
        if (target !in 0 until pager.pageCount) return
        scope.launch {
            if (eink) pager.scrollToPage(target) else pager.animateScrollToPage(target)
        }
    }

    override fun goTo(page: Int, words: PageBox?) {
        val spreads = spreads
        // Before the spreads are known, the pager starts there once they are.
        if (spreads == null) {
            pending = page
            return
        }
        reading = page
        // The spread being read shows whole too, so words found on it are in view, as does the
        // half of a wide page they're on.
        resetZoom()
        scope.launch { pager.scrollToPage(spreads.indexOf(page, words, rightToLeft)) }
    }

    override fun onScreen(): IntRange? {
        val spreads = spreads ?: return null
        val shown = pager.layoutInfo.visiblePagesInfo.map { it.index }
        if (shown.isEmpty()) return null
        return spreads.pagesOf(shown.min()).first..spreads.pagesOf(shown.max()).last
    }

    /** A page turned to shows whole, so going back to a place goes back to its page. */
    override fun goTo(place: PagePlace) = goTo(place.page)

    override suspend fun follow(page: Int, lines: List<PageBox>) {
        snapshotFlow { pager.isScrollInProgress || touching || zooms > 0 }.first { !it }
        // Of a wide page shown a half at a time, the half the sentence starts on.
        val line = lines.firstOrNull()
        val shown = spreads?.indexOf(page, line, rightToLeft) == pager.currentPage
        if (!shown) goTo(page, line)
    }

    override fun zoomBy(factor: Float, focus: Offset) {
        val to = (zoom * factor).coerceIn(1f, MAX_ZOOM)
        offset = within(focus - (focus - offset) * (to / zoom), to)
        zoom = to
    }

    override fun zoomAtMiddle() = toggleZoom(Offset(box.width / 2f, box.height / 2f))

    override fun toggleZoom(focus: Offset) {
        val from = zoom
        val to = if (from > ZOOMED) 1f else DOUBLE_TAP_ZOOM
        if (eink) {
            zoomBy(to / from, focus)
        } else {
            // Counted from the tap, before the zoom's first frame, for following to wait from then.
            zooms++
            scope
                .launch { animate(from, to) { value, _ -> zoomBy(value / zoom, focus) } }
                .invokeOnCompletion { zooms-- }
        }
    }

    /** Whether the zoomed spread can be dragged the way [direction] heads. */
    fun canPan(direction: Offset): Boolean {
        if (zoom <= 1f) return false
        if (abs(direction.y) > abs(direction.x)) return true
        return if (direction.x > 0) offset.x < -EDGE else offset.x > box.width * (1 - zoom) + EDGE
    }

    fun panBy(delta: Offset) {
        offset = within(offset + delta, zoom)
    }

    /** Shows the spread whole again, as when the page turns. */
    fun resetZoom() {
        zoom = 1f
        offset = Offset.Zero
    }

    /** [moved], kept to where the spread zoomed to [zoom] still covers its box. */
    private fun within(moved: Offset, zoom: Float) =
        Offset(
            moved.x.coerceIn(box.width * (1 - zoom), 0f),
            moved.y.coerceIn(box.height * (1 - zoom), 0f),
        )

    companion object {
        /**
         * Keeps the page across a new activity, as when the phone turns. The pages made anew for
         * another opening of the book, [opened] once Android stopped kendai in the background, go
         * to its [start] instead, where the voice can have read on to meanwhile.
         */
        fun saver(start: Int, opened: Long, scope: CoroutineScope) =
            Saver<TurningPagesState, List<Any>>(
                save = { state -> state.page()?.let { listOf(state.opened, it) } },
                restore = { (kept, page) ->
                    TurningPagesState(if (kept == opened) page as Int else start, opened, scope)
                },
            )

        private const val ZOOMED = 1.01f
        private const val DOUBLE_TAP_ZOOM = 2.5f

        /** How near its edge a zoomed spread counts as there, in pixels. */
        private const val EDGE = 0.5f
    }
}

@Composable
internal fun rememberTurningPagesState(start: Int, opened: Long): TurningPagesState {
    val scope = rememberCoroutineScope()
    return rememberSaveable(saver = TurningPagesState.saver(start, opened, scope)) {
        TurningPagesState(start, opened, scope)
    }
}
