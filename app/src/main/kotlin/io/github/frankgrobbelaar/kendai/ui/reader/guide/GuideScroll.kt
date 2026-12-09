package io.github.frankgrobbelaar.kendai.ui.reader.guide

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import io.github.frankgrobbelaar.kendai.places.GuidePlace
import io.github.frankgrobbelaar.kendai.ui.reader.PageTurn
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Where the screen is in a guide: its [place], and the lines [shown] on it, counting from 0. */
@Immutable internal data class GuideWhere(val place: GuidePlace, val shown: IntRange)

/**
 * A guide's lines scrolling down the screen, in rows of text all as tall as each other: a line that
 * wraps takes more than one. A screen turned forward brings the first row that isn't all on the
 * screen to its top, and one turned back the row at its top to just under its foot, so nothing is
 * missed or read twice. The place is kept across a new activity, as when the phone turns.
 */
@Stable
internal class GuideScroll(start: GuidePlace, private val scope: CoroutineScope) {
    val list = LazyListState(firstVisibleItemIndex = start.line)

    /** How tall a row of text is, in pixels, once it's known: the place counts in rows. */
    private var rowHeight by mutableIntStateOf(0)

    /** Where to go once the rows are known; after that, the place is the list's. */
    private var pending by mutableStateOf<GuidePlace?>(start)

    /** Whether turns are made at once, as in e-ink, rather than scrolled to. */
    var instant = false

    // One turn at a time, each from where the one before it ended.
    private val turning = Mutex()

    /** Where the screen is, once the rows are known and the lines laid out. */
    fun where(): GuideWhere? {
        val height = rowHeight
        if (pending != null || height == 0) return null
        val visible = list.layoutInfo.visibleItemsInfo
        if (visible.isEmpty()) return null
        val place =
            GuidePlace(
                line = list.firstVisibleItemIndex,
                down = list.firstVisibleItemScrollOffset.toFloat() / height,
            )
        return GuideWhere(place, visible.first().index..visible.last().index)
    }

    /** Whether line [line] is on the screen, if only in part. */
    fun isShowing(line: Int): Boolean {
        val visible = list.layoutInfo.visibleItemsInfo
        return visible.isNotEmpty() && line in visible.first().index..visible.last().index
    }

    /** How many rows the screen shows whole. */
    val rows: Int
        get() = if (rowHeight == 0) 0 else viewport() / rowHeight

    /**
     * Rows of text are [height] pixels tall now, as when the window changes size: the screen stays
     * at the same place in the guide.
     */
    fun layOut(height: Int) {
        val place = Snapshot.withoutReadObservation { pending ?: where()?.place }
        rowHeight = height
        pending = null
        if (place != null) goTo(place)
    }

    /** Goes to [place] at once. */
    fun goTo(place: GuidePlace) {
        val height = Snapshot.withoutReadObservation { rowHeight }
        if (height == 0) {
            pending = place
            return
        }
        list.requestScrollToItem(place.line, (place.down * height).roundToInt())
    }

    /** Turns a screen, as a tap at the side or a page key does. */
    fun turn(turn: PageTurn) {
        val forward = turn == PageTurn.Forward || turn == PageTurn.Right
        scope.launch {
            turning.withLock {
                val by = if (forward) forwardBy() else backBy()
                if (by != 0) {
                    if (instant) list.scrollBy(by.toFloat()) else list.animateScrollBy(by.toFloat())
                }
            }
        }
    }

    /** How far to scroll to bring the first row not all on the screen to its top. */
    private fun forwardBy(): Int {
        val height = rowHeight.takeIf { it > 0 } ?: return 0
        val cut = list.firstVisibleItemScrollOffset % height
        val by = (cut + viewport()) / height * height - cut
        // A window shorter than a row scrolls most of itself.
        return if (by > 0) by else (viewport() * MOST_OF_A_SCREEN).roundToInt()
    }

    /** How far to scroll back to bring the row at the top of the screen to just under its foot. */
    private fun backBy(): Int {
        val height = rowHeight.takeIf { it > 0 } ?: return 0
        val cut = list.firstVisibleItemScrollOffset % height
        val rows = viewport() / height
        // A row cut off at the top is shown whole at the foot.
        val by = if (cut > 0) (1 - rows) * height - cut else -rows * height
        return if (by < 0) by else -(viewport() * MOST_OF_A_SCREEN).roundToInt()
    }

    private fun viewport(): Int = list.layoutInfo.viewportSize.height

    companion object {
        fun saver(scope: CoroutineScope) =
            Saver<GuideScroll, List<Float>>(
                save = { scroll ->
                    val place = scroll.pending ?: scroll.where()?.place
                    place?.let { listOf(it.line.toFloat(), it.down) }
                },
                restore = { (line, down) -> GuideScroll(GuidePlace(line.toInt(), down), scope) },
            )

        private const val MOST_OF_A_SCREEN = 0.9f
    }
}

/** The guide's scroll, opening at [start], or where it was before a new activity. */
@Composable
internal fun rememberGuideScroll(start: GuidePlace): GuideScroll {
    val scope = rememberCoroutineScope()
    return rememberSaveable(saver = GuideScroll.saver(scope)) { GuideScroll(start, scope) }
}
