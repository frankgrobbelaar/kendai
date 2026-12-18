package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import io.github.frankgrobbelaar.kendai.books.PageBox
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.ui.reader.PageTurn
import io.github.frankgrobbelaar.kendai.ui.reader.SIDE_SHARE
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
     * fingers: a finger on them, a fling, a double tap's zoom, or a turn sliding.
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
    /** Whether a finger is on the pages, from the first down until the last is up. */
    var touching: Boolean

    /** Zooms in on [focus] for a double tap, or back out if it's zoomed in already. */
    fun toggleZoom(focus: Offset)

    /** The same for what has no finger to say where, such as TalkBack's action: the middle. */
    fun zoomAtMiddle()
}

/**
 * Pinching zooms [pages], and says when it's over. It looks at touches before what's under them
 * does, and takes them as soon as two fingers are down, so the pages don't scroll or turn under the
 * pinch. Seeing every finger first, it says while one is on a book's pages ([Zoomable.touching]).
 */
internal fun Modifier.pinchToZoom(pages: Pinchable): Modifier =
    pointerInput(pages) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val book = pages as? Zoomable
            var pinched = false
            try {
                book?.touching = true
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.count { it.pressed } >= 2) {
                        val factor = event.calculateZoom()
                        if (factor != 1f) {
                            pages.zoomBy(factor, event.calculateCentroid())
                            pinched = true
                        }
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                } while (event.changes.any { it.pressed })
            } finally {
                book?.touching = false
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
                x < SIDE_SHARE -> onTap(PageTurn.Left)
                x > 1 - SIDE_SHARE -> onTap(PageTurn.Right)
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
 * Drags pan a zoomed-in page: with [canPan] saying whether it can go the way a drag first heads,
 * and [panBy] moving it. A drag the page can't take, as at its edge, is left to what's under it, so
 * the pager turns the page instead.
 */
internal fun Modifier.dragToPan(
    key: Any,
    canPan: (Offset) -> Boolean,
    panBy: (Offset) -> Unit,
): Modifier =
    pointerInput(key) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            // How far the finger has moved and not panned yet: until the drag's past the touch
            // slop, all of it, and after that, since the last move.
            var travelled = Offset.Zero
            var panning = false
            var change = awaitOnlyFinger(down.id)
            while (change != null) {
                travelled += change.positionChange()
                if (!panning && travelled.getDistance() >= viewConfiguration.touchSlop) {
                    if (!canPan(travelled)) return@awaitEachGesture
                    panning = true
                }
                if (panning) {
                    panBy(travelled)
                    travelled = Offset.Zero
                    change.consume()
                }
                change = awaitOnlyFinger(down.id)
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

/**
 * A PDF's [page] whose words can be selected, as [selection] has them: touches on it are for its
 * words ([wordTouches]), the menu finds them where the page is placed, and TalkBack's long click,
 * labelled [selectText], selects its text whole, as it has no handles to drag. A comic's page has
 * no [selection].
 */
internal fun Modifier.selectableWords(
    page: Int,
    selection: PageSelection?,
    selectText: String,
    marks: () -> MarksOnPage,
    layer: (width: Int) -> Float,
    onHighlight: (id: String) -> Unit,
): Modifier {
    if (selection == null) return this
    return semantics {
            onLongClick(selectText) {
                selection.selectPage(page)
                true
            }
        }
        .onPlaced { selection.placed(page, it) }
        .wordTouches(page, selection, marks, layer, onHighlight)
}

/**
 * Touches on a PDF's [page] for its words, as [selection] has them: a long press selects the word
 * there, and a drag from a handle of words selected on the page moves that end. A tap opens the
 * highlight under it with [onHighlight], unless a link on the page takes it first; but while words
 * are selected, a tap anywhere on the page, a link's too, only puts them away. The page's [marks]
 * say where its highlights, words and handles are; the page is shown [layer] times the size it's
 * laid out at, for a page width in pixels, as a zoomed spread is, and its handles are as big on the
 * screen whatever its zoom. A touch the selection takes is taken from what's on, under and around
 * the page, so it isn't a link's, a scroll, a turn or a tap.
 */
private fun Modifier.wordTouches(
    page: Int,
    selection: PageSelection,
    marks: () -> MarksOnPage,
    layer: (width: Int) -> Float,
    onHighlight: (id: String) -> Unit,
): Modifier =
    pointerInput(page, selection) {
        fun shareOf(at: Offset) = Offset(at.x / size.width, at.y / size.height)
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val scale = layer(size.width)
            val handle =
                handleNear(
                    lines = marks().selected,
                    at = down.position,
                    page = size.toSize(),
                    handle = HANDLE.toPx() / scale,
                    reach = HANDLE_REACH.toPx() / scale,
                )
            if (handle != null) {
                down.consume()
                selection.grab(handle, shareOf(down.position))
                holdFinger(down.id, selection) { selection.dragTo(shareOf(it)) }
                return@awaitEachGesture
            }
            // While words are selected, the page looks at a tap before anything on it can.
            val selecting = selection.selecting
            val pass = if (selecting) PointerEventPass.Initial else PointerEventPass.Main
            val longPress = viewConfiguration.longPressTimeoutMillis
            when (val touch = withTimeoutOrNull(longPress) { touchAfter(down, pass) }) {
                // Held long enough to be a long press.
                null -> {
                    selection.selectWordAt(page, shareOf(down.position))
                    holdFinger(down.id, selection) {}
                }
                is Touch.Tap -> {
                    val at = shareOf(touch.up.position)
                    val tapped = marks().highlights.lastOrNull { it.isAt(at) }
                    if (selecting || tapped != null) touch.up.consume()
                    if (selecting) selection.putAway() else tapped?.let { onHighlight(it.id) }
                }
                Touch.Other -> Unit
            }
        }
    }

/** Whether the highlight is drawn [at] a spot on its page, as shares of it. */
private fun PageHighlight.isAt(at: Offset): Boolean = boxes.any { it.contains(at.x, at.y) }

/** What a touch on a page turns out to be, if it isn't held long enough to be a long press. */
private sealed interface Touch {
    data class Tap(val up: PointerInputChange) : Touch

    /** A drag, a pinch, or a tap a link on the page took. */
    data object Other : Touch
}

/**
 * What the touch that went [down] turns out to be, from what it does next, seen in [pass]: a tap if
 * it's lifted where it went down, and something else if it moves, another finger joins it, or
 * something takes it, as a link on the page takes a tap after the page's own look at it.
 */
private suspend fun AwaitPointerEventScope.touchAfter(
    down: PointerInputChange,
    pass: PointerEventPass,
): Touch {
    var touch: Touch? = null
    while (touch == null) {
        val event = awaitPointerEvent(pass)
        val change = event.changes.firstOrNull { it.id == down.id }
        val moved =
            change != null &&
                (change.position - down.position).getDistance() > viewConfiguration.touchSlop
        touch =
            when {
                change == null || change.isConsumed || moved -> Touch.Other
                event.changes.count { it.pressed } > 1 -> Touch.Other
                !change.pressed -> Touch.Tap(change)
                else -> null
            }
    }
    return touch
}

/**
 * Follows the finger [id], which the [selection] holds, with [onMove] until it's lifted, and then
 * lets it go. Each of its moves is taken before anything on the page sees it, as a link, or
 * anything around it, as the pages' scrolling and taps.
 */
private suspend fun AwaitPointerEventScope.holdFinger(
    id: PointerId,
    selection: PageSelection,
    onMove: (Offset) -> Unit,
) {
    try {
        do {
            val change =
                awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == id }
            change?.consume()
            val held = change?.pressed == true
            if (held) onMove(change.position)
        } while (held)
    } finally {
        selection.letGo()
    }
}

/**
 * The end of the words drawn in [lines] on a [page] whose handle is within [reach] of the spot
 * [at], the nearer of the two if both are; null if neither is. All in the page's pixels, as its
 * handles are [handle] big.
 */
private fun handleNear(
    lines: List<PageBox>,
    at: Offset,
    page: Size,
    handle: Float,
    reach: Float,
): SelectionEnd? {
    if (lines.isEmpty()) return null
    return SelectionEnd.entries
        .map { it to (handleBox(lines, it, page, handle).center - at).getDistance() }
        .filter { (_, distance) -> distance <= reach }
        .minByOrNull { (_, distance) -> distance }
        ?.first
}

/**
 * Where [end]'s handle hangs under the words drawn in [lines] on a [page], [handle] big, all in its
 * pixels, as on the design's reading-tools board: the start's to the left of the words' first
 * letter, its corner at the letter's foot, and the end's to the right of their last letter.
 */
internal fun handleBox(lines: List<PageBox>, end: SelectionEnd, page: Size, handle: Float): Rect =
    if (end == SelectionEnd.Start) {
        val first = lines.first()
        val corner = Offset(first.left * page.width, first.bottom * page.height)
        Rect(corner.x - handle, corner.y, corner.x, corner.y + handle)
    } else {
        val last = lines.last()
        val corner = Offset(last.right * page.width, last.bottom * page.height)
        Rect(corner.x, corner.y, corner.x + handle, corner.y + handle)
    }

/** How big a selection's handle is, and how far from its middle a finger takes hold of it. */
internal val HANDLE = 16.dp
private val HANDLE_REACH = 24.dp
