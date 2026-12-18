package io.github.frankgrobbelaar.kendai.ui.reader.guide

import android.os.Bundle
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
import io.github.frankgrobbelaar.kendai.places.GuidePlace
import io.github.frankgrobbelaar.kendai.ui.reader.PageTurn
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Where the screen is in a guide: its [place], and the lines [shown] on it, counting from 0, from
 * the first with half a row of it or more on the screen.
 */
@Immutable internal data class GuideWhere(val place: GuidePlace, val shown: IntRange)

/**
 * A guide's lines scrolling down the screen, in rows of text all as tall as each other: a line that
 * wraps takes more than one. A screen turned forward brings the first row that isn't all on the
 * screen to its top, and one turned back the row at its top to just under its foot, so nothing is
 * missed or read twice. The place is kept across a new activity, as when the phone turns, for the
 * guide's opening it's made in ([opened]).
 */
@Stable
internal class GuideScroll(
    start: GuidePlace,
    private val opened: Long,
    private val scope: CoroutineScope,
) {
    val list = LazyListState(firstVisibleItemIndex = start.line)

    /** How tall a row of text is, in pixels, once it's known: the place counts in rows. */
    private var rowHeight by mutableIntStateOf(0)

    /** Where to go once the rows are known; after that, the place is the list's. */
    private var pending by mutableStateOf<GuidePlace?>(start)

    /**
     * The line a pinch zooms on, to keep where it is as the rows next change height; else the line
     * at the top of the screen stays at the top.
     */
    private var anchor: Anchor? = null

    /**
     * The place last gone to, and where the list put it: while the list stays there, the place is
     * the one gone to, exactly, so rounding to pixels doesn't drift it as the window keeps changing
     * size, as while split screen's divider is dragged.
     */
    private var went: Went? = null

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
        val line = list.firstVisibleItemIndex
        val offset = list.firstVisibleItemScrollOffset
        val place =
            went?.takeIf { it.line == line && it.offset == offset }?.place
                ?: GuidePlace(line, down = offset.toFloat() / height)
        // A sliver of a line at the top, less than half a row of it, isn't the line being read.
        val first = visible.first()
        val top =
            if (visible.size > 1 && first.offset + first.size < height / 2) visible[1] else first
        return GuideWhere(place, top.index..visible.last().index)
    }

    /**
     * Where the top of the screen goes with [place] brought [fromTop] pixels down it: as the lines
     * on the screen are laid out, if its line is one of them, and no further down than brings the
     * guide's last line to the foot; otherwise as near as can be told, each line over it a row
     * tall, as one not read yet is. Less than a row up or down, as for a find about where it comes
     * already, it stays where it is, though that's just over or under the line the top is on.
     */
    fun topWith(place: GuidePlace, fromTop: Int = 0): GuidePlace {
        val height = rowHeight.takeIf { it > 0 } ?: return place
        val down = (place.down * height).roundToInt() - fromTop
        val visible = list.layoutInfo.visibleItemsInfo
        val on = visible.firstOrNull { it.index == place.line } ?: return place.at(place.line, down)
        val last = visible.last()
        val end =
            if (last.index == list.layoutInfo.totalItemsCount - 1) {
                last.offset + last.size - viewport()
            } else {
                Int.MAX_VALUE
            }
        val y = minOf(on.offset + down, end)
        if (abs(y) < height) {
            return place.at(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        }
        val over = visible.lastOrNull { it.offset <= y } ?: visible.first()
        return place.at(over.index, y - over.offset)
    }

    /**
     * This place moved to [y] pixels down line [line], or up the lines over it if that's less than
     * none, each of those a row tall, and none over the first.
     */
    private fun GuidePlace.at(line: Int, y: Int): GuidePlace {
        val height = rowHeight
        val rows = if (y >= 0) 0 else minOf(line, (height - 1 - y) / height)
        return copy(line = line - rows, down = maxOf(y + rows * height, 0).toFloat() / height)
    }

    /** Whether line [line] is on the screen, if only in part. */
    fun isShowing(line: Int): Boolean {
        val visible = list.layoutInfo.visibleItemsInfo
        return visible.isNotEmpty() && line in visible.first().index..visible.last().index
    }

    /** How tall the screen is, in pixels. */
    val height: Int
        get() = viewport()

    /** How far down the screen line [line]'s top is, in pixels, if it's on the screen. */
    fun topOf(line: Int): Int? =
        list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == line }?.offset

    /**
     * Scrolls as many pixels as [by] says, as a turn does: after the one being made, if one is, so
     * it says how far once that's done; and at once if turns are [instant] or it's not to [slide].
     */
    suspend fun scrollBy(slide: Boolean = true, by: () -> Int) {
        turning.withLock {
            val distance = by().toFloat()
            if (distance == 0f) return@withLock
            if (instant || !slide) list.scrollBy(distance) else list.animateScrollBy(distance)
        }
    }

    /**
     * Rows of text are [height] pixels tall, as they are once the guide is set, and again when the
     * window changes size or the guide is zoomed: the screen stays at the same place in the guide,
     * or the line a pinch zooms on stays under it.
     */
    fun layOut(height: Int) {
        if (height == rowHeight && pending == null) {
            anchor = null
            return
        }
        val kept = anchor ?: (pending ?: where()?.place)?.let { Anchor(it, fromTop = 0) }
        rowHeight = height
        pending = null
        anchor = null
        if (kept != null) goTo(kept.place, kept.fromTop)
    }

    /**
     * Keeps the line [y] pixels down the screen where it is as the rows next change height, as a
     * pinch zooms in or out on it.
     */
    fun keepAt(y: Float) {
        val height = rowHeight.takeIf { it > 0 } ?: return
        val at = y.roundToInt()
        val item =
            list.layoutInfo.visibleItemsInfo.firstOrNull {
                at in it.offset until it.offset + it.size
            } ?: return
        anchor = Anchor(GuidePlace(item.index, down = (y - item.offset) / height), at)
    }

    /** Goes to [place] at once, bringing it [fromTop] pixels down the screen. */
    fun goTo(place: GuidePlace, fromTop: Int = 0) {
        val height = rowHeight
        if (height == 0) {
            pending = place
            return
        }
        val offset = (place.down * height).roundToInt() - fromTop
        // Before the line, the list goes back through the lines above it.
        list.requestScrollToItem(place.line, offset)
        went = if (fromTop == 0) Went(place, place.line, offset) else null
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

    /** A place to keep [fromTop] pixels down the screen. */
    private class Anchor(val place: GuidePlace, val fromTop: Int)

    /** A [place] gone to, which put the list's [offset] pixels down [line]. */
    private class Went(val place: GuidePlace, val line: Int, val offset: Int)

    companion object {
        /**
         * Keeps the line, as a whole number, and how far down it the screen's top is. A scroll made
         * anew for another opening of the guide, [opened] once Android stopped kendai in the
         * background, goes to its [start] instead, where the voice can have read on to meanwhile.
         */
        fun saver(start: GuidePlace, opened: Long, scope: CoroutineScope) =
            Saver<GuideScroll, Bundle>(
                save = { scroll ->
                    (scroll.pending ?: scroll.where()?.place)?.let { place ->
                        Bundle().apply {
                            putLong(OPENED, scroll.opened)
                            putInt(LINE, place.line)
                            putFloat(DOWN, place.down)
                        }
                    }
                },
                restore = { kept ->
                    val place =
                        if (kept.getLong(OPENED) == opened) {
                            GuidePlace(kept.getInt(LINE), kept.getFloat(DOWN))
                        } else {
                            start
                        }
                    GuideScroll(place, opened, scope)
                },
            )

        private const val OPENED = "opened"
        private const val LINE = "line"
        private const val DOWN = "down"
        private const val MOST_OF_A_SCREEN = 0.9f
    }
}

/**
 * The guide's scroll, opening at [start], or where it was before a new activity, if that was for
 * the same opening of the guide, [opened].
 */
@Composable
internal fun rememberGuideScroll(start: GuidePlace, opened: Long): GuideScroll {
    val scope = rememberCoroutineScope()
    return rememberSaveable(saver = GuideScroll.saver(start, opened, scope)) {
        GuideScroll(start, opened, scope)
    }
}
