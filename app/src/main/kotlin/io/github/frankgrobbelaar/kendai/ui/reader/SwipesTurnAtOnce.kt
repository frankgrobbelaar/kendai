package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.ui.reader.pages.awaitOnlyFinger
import kotlin.math.abs

/**
 * A swipe across a book's pages turns them at once, as a comic's do in e-ink, where pages don't
 * slide, rather than Readium's pager dragging them across: once a finger alone has gone further
 * than the touch slop, the touch is kendai's, so what's under it lets go. As the finger lifts, if
 * it went mostly across in all, and [SWIPE] or more, the page turns the way it went ([onSwipe]):
 * it's judged then, as a finger can set off one way and go on another. Swiping left brings the page
 * on the right, as a tap there does. A drag mostly up or down, or a nudge, turns nothing, and is
 * taken all the same, so the pager doesn't slide by however far it drifts across. A page zoomed in
 * that can still pan the way the finger heads ([canPan], told how it's moved) pans as before, and a
 * finger held still first is choosing words, so its touch is the page's. A new [key] starts afresh,
 * as [canPan] and [onSwipe] go with it.
 */
internal fun Modifier.swipesTurnAtOnce(
    key: Any?,
    canPan: (moved: Offset) -> Boolean,
    onSwipe: (PageTurn) -> Unit,
): Modifier =
    pointerInput(key) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var moved = Offset.Zero
            var change = awaitOnlyFinger(down.id)
            while (change != null) {
                moved += change.positionChange()
                if (moved.getDistance() > viewConfiguration.touchSlop) {
                    val held =
                        change.uptimeMillis - down.uptimeMillis >=
                            viewConfiguration.longPressTimeoutMillis
                    if (held || canPan(moved)) return@awaitEachGesture
                    change.consume()
                    val swiped = moved + swipeOf(down.id)
                    if (abs(swiped.x) > abs(swiped.y) && abs(swiped.x) >= SWIPE.toPx()) {
                        onSwipe(if (swiped.x < 0) PageTurn.Right else PageTurn.Left)
                    }
                    return@awaitEachGesture
                }
                change = awaitOnlyFinger(down.id)
            }
        }
    }

/**
 * Takes every touch until the last finger lifts, as a swipe's, so nothing under it moves: how much
 * further the finger [id] went.
 */
private suspend fun AwaitPointerEventScope.swipeOf(id: PointerId): Offset {
    var went = Offset.Zero
    do {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        for (change in event.changes) {
            if (change.id == id) went += change.positionChange()
            change.consume()
        }
    } while (event.changes.any { it.pressed })
    return went
}

/** How far across a swipe goes at the least to turn the page: further than a nudge. */
private val SWIPE = 40.dp
