@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.TapSides
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.readium.navigator.common.InputListener
import org.readium.navigator.common.OverflowController
import org.readium.navigator.common.TapContext
import org.readium.navigator.common.TapEvent
import org.readium.r2.navigator.preferences.ReadingProgression
import org.readium.r2.shared.ExperimentalReadiumApi

/**
 * The turn a tap at the left side of the page makes, as [TapSides] has it; null if it makes none.
 */
internal val TapSides.left: PageTurn?
    get() =
        when (this) {
            TapSides.Sides -> PageTurn.Left
            TapSides.Reversed -> PageTurn.Right
            TapSides.BothOn -> PageTurn.Forward
            TapSides.Neither -> null
        }

/**
 * The turn a tap at the right side of the page makes, as [TapSides] has it; null if it makes none.
 */
internal val TapSides.right: PageTurn?
    get() =
        when (this) {
            TapSides.Sides -> PageTurn.Right
            TapSides.Reversed -> PageTurn.Left
            TapSides.BothOn -> PageTurn.Forward
            TapSides.Neither -> null
        }

/**
 * The turn a tap [x] across the page makes, from 0 at its left edge to 1 at its right: at its
 * sides, the share of the width nearest each edge every reader's taps go by ([SIDE_SHARE]), as
 * [TapSides] has it, and none in the middle.
 */
internal fun TapSides.turnAt(x: Float): PageTurn? =
    when {
        x < SIDE_SHARE -> left
        x > 1 - SIDE_SHARE -> right
        else -> null
    }

/** Whether this turn goes on through a book read [rightToLeft] or not, rather than back. */
internal fun PageTurn.isForward(rightToLeft: Boolean): Boolean =
    when (this) {
        PageTurn.Forward -> true
        PageTurn.Backward -> false
        PageTurn.Left -> rightToLeft
        PageTurn.Right -> !rightToLeft
    }

/**
 * Taps on a page Readium shows, which [controller] turns. At its sides, the readers' share of the
 * width but no narrower than Readium's own least, a tap turns the page as [sides] has it, in
 * [scope], if it can go that way; any other tap goes to [fallback], as one in the middle does, or
 * any on a page that scrolls, as with Readium's own listener.
 */
internal class SideTaps(
    private val controller: OverflowController?,
    private val sides: TapSides,
    private val fallback: InputListener,
    private val scope: CoroutineScope,
) : InputListener {
    override fun onTap(event: TapEvent, context: TapContext) {
        if (!turned(event, context)) fallback.onTap(event, context)
    }

    private fun turned(event: TapEvent, context: TapContext): Boolean {
        val pages = controller ?: return false
        if (pages.overflow.scroll) return false
        val width = context.viewport.width
        val side = maxOf(width * SIDE_SHARE, LEAST_SIDE)
        val turn =
            when {
                event.offset.x < side -> sides.left
                event.offset.x > width - side -> sides.right
                else -> null
            } ?: return false
        val forward = turn.isForward(pages.overflow.readingProgression == ReadingProgression.RTL)
        val possible = if (forward) pages.canMoveForward else pages.canMoveBackward
        if (!possible) return false
        scope.launch { if (forward) pages.moveForward() else pages.moveBackward() }
        return true
    }

    private companion object {
        /** Readium's own least for a side. */
        val LEAST_SIDE = 80.dp
    }
}
