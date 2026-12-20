package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.TapSides
import io.github.frankgrobbelaar.kendai.books.fitted
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.ui.reader.PageTurn
import io.github.frankgrobbelaar.kendai.ui.reader.pageActionLabels
import io.github.frankgrobbelaar.kendai.ui.reader.pageActions
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Pages turned one spread at a time, as on the design's comic board: each spread as big as fits, a
 * page alone or two side by side, with the cover alone; right to left for manga. Where they go one
 * by one, a wide page shows a half at a time if they're [split]. Swiping turns, or in e-ink, where
 * pages don't slide, a swipe turns at once, and a tap at a side turns as the [sides] have it.
 * Pinching or double-tapping zooms. What's over the pages is as their [overlay] has it: a tap on a
 * link or on a PDF's words is theirs, not [onTap]'s, a finger the PDF's selection holds doesn't
 * pan, and words selected are put away as the spread turns. Where the reader is goes to [onMove]:
 * the place, the pages showing, and whether only a wide page's first half of two shows.
 */
@Composable
internal fun TurningPages(
    state: TurningPagesState,
    pages: Int,
    twoPages: Boolean,
    split: Boolean,
    rightToLeft: Boolean,
    aspects: ImmutableList<Float>?,
    pictures: PagePictures,
    eink: Boolean,
    comic: Boolean,
    sides: TapSides,
    overlay: PageOverlay,
    onMove: (place: PagePlace, showing: IntRange, firstHalf: Boolean) -> Unit,
    onTap: (PageTurn?) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Where they go two by two, a page wider than it's tall has a spread of its own, and one by
    // one, it can have two, a half each; each page's shape is known as the book opens, so the
    // spreads don't change as pages are drawn.
    val spreads =
        remember(pages, twoPages, aspects, split) {
            Spreads(pages, twoPages, aspects?.let(Spreads::wideOf).orEmpty(), split)
        }
    LayOutOnApply(state, spreads) { state.layOut(spreads) }
    SideEffect {
        state.rightToLeft = rightToLeft
        state.eink = eink
    }
    val selection = overlay.selection
    FollowSpreads(state, spreads, selection, onMove)
    val swipe = if (eink) state::turn else null
    val canPan =
        remember(state, selection) {
            { drag: Offset -> selection?.holding != true && state.canPan(drag) }
        }
    HorizontalPager(
        state = state.pager,
        modifier =
            modifier
                .fillMaxSize()
                // A zoomed-in page stays above the footer's strip.
                .clipToBounds()
                .onSizeChanged { state.box = it }
                .pinchToZoom(state)
                .dragToPan(state, canPan, state::panBy)
                .pageTaps(state, sides, onTap, swipe)
                .pageActions(
                    pageActionLabels(),
                    state::turn,
                    { onTap(null) },
                    state::zoomAtMiddle,
                ),
        reverseLayout = rightToLeft,
        beyondViewportPageCount = 1,
        userScrollEnabled = !eink,
        key = { spreads.keyOf(it) },
    ) { spread ->
        val current = spread == state.pager.currentPage
        Spread(
            pages = spreads.pagesOf(spread),
            half = spreads.halfOf(spread),
            halves = spreads.halves(spread),
            rightToLeft = rightToLeft,
            state = state.takeIf { current },
            aspects = aspects,
            pictures = pictures,
            comic = comic,
            shadows = !eink,
            overlay = overlay,
        )
    }
}

/**
 * What the [state]'s spread shows, its pages and the half of a wide page split in two, reported
 * with [onMove] as it changes, whether it's turned or [spreads] are laid out anew: two pages turned
 * off can leave the first of them alone, or a wide page alone can stay as it was. Its halves, shown
 * in turn, are the same page, but only the second is its end. Each spread is shown whole as it's
 * turned to, so that's the place kept, and its zoom starts afresh whenever what it shows changes.
 * Words [selection] holds go with the spread turned from, which stays laid out beside the one
 * shown, however it was turned: a swipe, a key, a jump or the voice reading aloud.
 */
@Composable
private fun FollowSpreads(
    state: TurningPagesState,
    spreads: Spreads,
    selection: PageSelection?,
    onMove: (place: PagePlace, showing: IntRange, firstHalf: Boolean) -> Unit,
) {
    val move by rememberUpdatedState(onMove)
    val selected by rememberUpdatedState(selection)
    val laidOut by rememberUpdatedState(spreads)
    LaunchedEffect(state) {
        snapshotFlow {
            val spread = state.pager.currentPage
            laidOut.pagesOf(spread) to laidOut.halfOf(spread)
        }
            .distinctUntilChanged()
            .collect { (pages, half) ->
                state.resetZoom()
                selected?.putAway()
                move(state.placeAmong(pages), pages, half == Half.First)
            }
    }
}

/**
 * One spread, as big as fits with a little room around it: a page alone in the middle, or two
 * meeting at the spine, each in [halves] of the width, as the cover is too; but a wide page alone
 * has the whole width, as does a [half] of one. The spread being read zooms as [state] has it; the
 * others don't.
 */
@Composable
private fun Spread(
    pages: IntRange,
    half: Half?,
    halves: Boolean,
    rightToLeft: Boolean,
    state: TurningPagesState?,
    aspects: ImmutableList<Float>?,
    pictures: PagePictures,
    comic: Boolean,
    shadows: Boolean,
    overlay: PageOverlay,
) {
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .graphicsLayer {
                if (state != null) {
                    scaleX = state.zoom
                    scaleY = state.zoom
                    translationX = state.offset.x
                    translationY = state.offset.y
                    transformOrigin = TransformOrigin(0f, 0f)
                }
            }
            .padding(ROOM)
    ) {
        val slot =
            IntSize(
                if (halves) constraints.maxWidth / 2 else constraints.maxWidth,
                constraints.maxHeight,
            )
        val shown = pages.toList().let { if (rightToLeft) it.reversed() else it }
        Row(Modifier.align(Alignment.Center)) {
            shown.forEachIndexed { index, page ->
                val toSpine =
                    when {
                        shown.size == 1 -> Alignment.Center
                        index == 0 -> Alignment.CenterEnd
                        else -> Alignment.CenterStart
                    }
                Box(Modifier.sized(slot)) {
                    SpreadPage(
                        page = page,
                        half = half,
                        rightToLeft = rightToLeft,
                        slot = slot,
                        aspect = aspects?.get(page),
                        zoom = { state?.zoom ?: 1f },
                        pictures = pictures,
                        comic = comic,
                        shadows = shadows,
                        overlay = overlay,
                        modifier = Modifier.align(toSpine),
                    )
                }
            }
        }
    }
}

/**
 * A page of a spread, as big as fits in its [slot] at its shape: a PDF's is known before it's
 * drawn, a comic's once its picture is. A [half] of a wide page is as big as fits at its own shape,
 * its page drawn twice as wide and cut to it; in a book read [rightToLeft], the half read first is
 * the right one.
 */
@Composable
private fun SpreadPage(
    page: Int,
    half: Half?,
    rightToLeft: Boolean,
    slot: IntSize,
    aspect: Float?,
    zoom: () -> Float,
    pictures: PagePictures,
    comic: Boolean,
    shadows: Boolean,
    overlay: PageOverlay,
    modifier: Modifier = Modifier,
) {
    // A half's page is drawn as big as both halves need.
    val box = if (half == null) slot else IntSize(slot.width * 2, slot.height)
    val picture by rememberPicture(pictures, page, box)
    val shape = aspect ?: (picture as? Picture.Ready)?.image?.let { it.width.toFloat() / it.height }
    val shown = if (half == null) shape else shape?.let { it / 2 }
    val size =
        shown?.let { fitted(it, slot.width, slot.height) }?.let { (w, h) -> IntSize(w, h) } ?: slot
    val base = if (half == null) size else IntSize(size.width * 2, size.height)
    val shadow = if (comic) COMIC_SHADOW else PAGE_SHADOW
    PageView(
        page = page,
        picture = picture,
        base = base,
        zoom = zoom,
        pictures = pictures,
        paper = !comic,
        description = descriptionOf(page, half),
        overlay = overlay,
        modifier =
            modifier
                .then(
                    if (shadows && picture is Picture.Ready) {
                        Modifier.pageShadow(shadow)
                    } else {
                        Modifier
                    }
                )
                .then(
                    if (half == null) Modifier.sized(size)
                    else Modifier.half(base, left = (half == Half.First) != rightToLeft)
                ),
    )
}

/** What TalkBack says of [page], counting from 0, or of a [half] of it. */
@Composable
private fun descriptionOf(page: Int, half: Half?): String =
    stringResource(
        when (half) {
            null -> R.string.reader_page_alone
            Half.First -> R.string.reader_page_first_half
            Half.Second -> R.string.reader_page_second_half
        },
        page + 1,
    )

/**
 * Lays out what it's on at [base] size and shows only its half on the [left], or else the one on
 * the right, so what's drawn, touched and found on the screen is that half's.
 */
private fun Modifier.half(base: IntSize, left: Boolean): Modifier =
    clipToBounds().layout { measurable, _ ->
        val placeable = measurable.measure(Constraints.fixed(base.width, base.height))
        val width = base.width / 2
        layout(width, base.height) { placeable.place(if (left) 0 else -width, 0) }
    }

/** The room around a spread, from the comic board. */
private val ROOM = 12.dp
