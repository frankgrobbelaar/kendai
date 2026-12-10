package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import io.github.frankgrobbelaar.kendai.books.PageBox
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.ui.reader.PageTurn
import kotlin.math.abs
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What the bars, the keys and taps at the sides ask of the pages: scrolling down the screen, or
 * turning one spread at a time.
 */
@Stable
internal sealed interface PageMover {
    /** How far the pages are zoomed in: 1 shows them at the size their fit gives them. */
    val zoom: Float

    fun turn(turn: PageTurn)

    /**
     * Goes to [page], counting from 0, with the [words] found on it in view, if they're given:
     * pages that scroll scroll and pan to them, and a page turned to shows whole.
     */
    fun goTo(page: Int, words: PageBox? = null)

    /** Goes back to [place], zoomed and moved across and down it as it was there. */
    fun goTo(place: PagePlace)

    /**
     * Follows the voice to a sentence read aloud on [page], drawn in [lines]: pages that scroll
     * scroll to it unless it's on the screen, and pages turned turn to it unless it's shown. A move
     * the reader is making finishes first, as following would take the pages from under their
     * fingers: a drag, a fling, a pinch, or a turn sliding.
     */
    suspend fun follow(page: Int, lines: List<PageBox>)

    /** The pages on the screen, whole or in part, counting from 0; null until they're laid out. */
    fun onScreen(): IntRange?
}

/** What zooms as it's pinched: a book's pages, or a guide. */
internal fun interface Pinchable {
    /** Zooms in by [factor], or out for less than 1, keeping what's under [focus] there. */
    fun zoomBy(factor: Float, focus: Offset)

    /** The fingers are lifted, and the pinch is over. */
    fun pinchEnded() = Unit
}

/** What a book's pages do as they're pinched and double-tapped. */
internal interface Zoomable : Pinchable {
    /** Whether the reader is pinching the pages, from the second finger down until all are up. */
    var pinching: Boolean

    /** Zooms in on [focus] for a double tap, or back out if it's zoomed in already. */
    fun toggleZoom(focus: Offset)
}

/**
 * Pinching zooms [pages], and says when it's over. It looks at touches before what's under them
 * does, and takes them as soon as two fingers are down, so the pages don't scroll or turn under the
 * pinch, and says while a book's pages are pinched ([Zoomable.pinching]).
 */
internal fun Modifier.pinchToZoom(pages: Pinchable): Modifier =
    pointerInput(pages) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val book = pages as? Zoomable
            var pinched = false
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.count { it.pressed } >= 2) {
                        book?.pinching = true
                        val factor = event.calculateZoom()
                        if (factor != 1f) {
                            pages.zoomBy(factor, event.calculateCentroid())
                            pinched = true
                        }
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                } while (event.changes.any { it.pressed })
            } finally {
                book?.pinching = false
            }
            if (pinched) pages.pinchEnded()
        }
    }

/**
 * Taps on the pages: at the sides, the third nearest each edge, a tap turns the page that way at
 * once; in the middle, it shows or hides the bars ([onTap] with no turn), unless a second tap soon
 * after makes it a double tap, which zooms. A touch that scrolls, turns or pinches isn't a tap. A
 * swipe nothing else takes, as in e-ink where pages don't slide, turns the page with [onSwipe].
 */
internal fun Modifier.pageTaps(
    pages: Zoomable,
    onTap: (PageTurn?) -> Unit,
    onSwipe: ((PageTurn) -> Unit)? = null,
): Modifier =
    pointerInput(pages, onTap, onSwipe) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val up = waitForUpOrCancellation() ?: return@awaitEachGesture
            val moved = up.position - down.position
            if (moved.getDistance() > viewConfiguration.touchSlop) {
                // Swiping left brings the page on the right, as a tap on the right does.
                if (onSwipe != null && abs(moved.x) > abs(moved.y)) {
                    onSwipe(if (moved.x < 0) PageTurn.Right else PageTurn.Left)
                }
                return@awaitEachGesture
            }
            val x = up.position.x / size.width
            when {
                x < SIDE -> onTap(PageTurn.Left)
                x > 1 - SIDE -> onTap(PageTurn.Right)
                else -> {
                    val again =
                        withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) {
                            awaitFirstDown()
                        }
                    if (again == null) {
                        onTap(null)
                    } else {
                        val secondUp = waitForUpOrCancellation()
                        if (secondUp != null) pages.toggleZoom(secondUp.position)
                    }
                }
            }
        }
    }

/**
 * Drags pan the zoomed-in spread of [pages]: if it can go the way a drag first heads
 * ([TurningPagesState.canPan]), it's moved, and [TurningPagesState.panning] while it is. A drag the
 * spread can't take, as at its edge, is left to what's under it, so the pager turns the page
 * instead.
 */
internal fun Modifier.dragToPan(pages: TurningPagesState): Modifier =
    pointerInput(pages) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            // How far the finger has moved and not panned yet: until the drag's past the touch
            // slop, all of it, and after that, since the last move.
            var travelled = Offset.Zero
            try {
                var change = awaitOnlyFinger(down.id)
                while (change != null) {
                    travelled += change.positionChange()
                    if (!pages.panning && travelled.getDistance() >= viewConfiguration.touchSlop) {
                        if (!pages.canPan(travelled)) return@awaitEachGesture
                        pages.panning = true
                    }
                    if (pages.panning) {
                        pages.panBy(travelled)
                        travelled = Offset.Zero
                        change.consume()
                    }
                    change = awaitOnlyFinger(down.id)
                }
            } finally {
                pages.panning = false
            }
        }
    }

/**
 * The next move of the finger [id], while it's the only one down; null once it's lifted, or a
 * second finger makes it a pinch, which is the pinch's.
 */
private suspend fun AwaitPointerEventScope.awaitOnlyFinger(id: PointerId): PointerInputChange? {
    val event = awaitPointerEvent(PointerEventPass.Initial)
    val change = event.changes.firstOrNull { it.id == id }
    return change?.takeIf { it.pressed && event.changes.count { other -> other.pressed } == 1 }
}

/** The share of the width at each side where a tap turns the page. */
private const val SIDE = 0.3f
