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
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.books.fitted
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.ui.reader.PageTurn
import io.github.frankgrobbelaar.kendai.ui.reader.pageActionLabels
import io.github.frankgrobbelaar.kendai.ui.reader.pageActions
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull

/**
 * Pages turned one spread at a time, as on the design's comic board: each spread as big as fits, a
 * page alone or two side by side, with the cover alone; right to left for manga. Swiping turns, or
 * in e-ink, where pages don't slide, a swipe turns at once. Pinching or double-tapping zooms.
 * What's over the pages is as their [overlay] has it: a tap on a link or on a PDF's words is
 * theirs, not [onTap]'s, a finger the PDF's selection holds doesn't pan, and words selected are put
 * away as the spread turns.
 */
@Composable
internal fun TurningPages(
    state: TurningPagesState,
    pages: Int,
    twoPages: Boolean,
    rightToLeft: Boolean,
    aspects: ImmutableList<Float>?,
    pictures: PagePictures,
    eink: Boolean,
    comic: Boolean,
    overlay: PageOverlay,
    onMove: (place: PagePlace, showing: IntRange) -> Unit,
    onTap: (PageTurn?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spreads = rememberSpreads(state, pages, twoPages, aspects, pictures)
    LayOutOnApply(state, spreads) { state.layOut(spreads) }
    SideEffect {
        state.rightToLeft = rightToLeft
        state.eink = eink
    }
    val move by rememberUpdatedState(onMove)
    val selection = overlay.selection
    val selected by rememberUpdatedState(selection)
    LaunchedEffect(state, spreads) {
        snapshotFlow { state.pager.currentPage }
            .distinctUntilChanged()
            .collect { spread ->
                // Each spread is shown whole as it's turned to, so that's the place kept. Words
                // selected go with the spread turned from, which stays laid out beside the one
                // shown, however it was turned: a swipe, a key, a jump or the voice reading aloud.
                state.resetZoom()
                selected?.putAway()
                val pages = spreads.pagesOf(spread)
                move(state.placeAmong(pages), pages)
            }
    }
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
                .pageTaps(state, onTap, swipe)
                .pageActions(
                    pageActionLabels(),
                    state::turn,
                    { onTap(null) },
                    state::zoomAtMiddle,
                ),
        reverseLayout = rightToLeft,
        beyondViewportPageCount = 1,
        userScrollEnabled = !eink,
        key = { spreads.pagesOf(it).first },
    ) { spread ->
        val current = spread == state.pager.currentPage
        Spread(
            pages = spreads.pagesOf(spread),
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
 * The spreads of a book's [pages], two by two or not. Where they go two by two, a page wider than
 * it's tall, as a comic's double page is, has a spread of its own: a PDF's are known from its
 * [aspects] as it opens, a comic's as [pictures] draws each, and those are laid out as they were
 * when the pages [state] turns were last still, as laying them out anew would stop a turn.
 */
@Composable
private fun rememberSpreads(
    state: TurningPagesState,
    pages: Int,
    twoPages: Boolean,
    aspects: ImmutableList<Float>?,
    pictures: PagePictures,
): Spreads {
    val known = remember(aspects) { aspects?.let(Spreads::wideOf) }
    val drawn by
        produceState(pictures.wide, state, pictures) {
            snapshotFlow { pictures.wide.takeUnless { state.pager.isScrollInProgress } }
                .filterNotNull()
                .collect { value = it }
        }
    val wide = if (twoPages) known ?: drawn else emptySet()
    return remember(pages, twoPages, wide) { Spreads(pages, twoPages, wide) }
}

/**
 * One spread, as big as fits with a little room around it: a page alone in the middle, or two
 * meeting at the spine, each in [halves] of the width, as the cover is too; but a wide page alone
 * has the whole width. The spread being read zooms as [state] has it; the others don't.
 */
@Composable
private fun Spread(
    pages: IntRange,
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
 * drawn, a comic's once its picture is.
 */
@Composable
private fun SpreadPage(
    page: Int,
    slot: IntSize,
    aspect: Float?,
    zoom: () -> Float,
    pictures: PagePictures,
    comic: Boolean,
    shadows: Boolean,
    overlay: PageOverlay,
    modifier: Modifier = Modifier,
) {
    val picture by rememberPicture(pictures, page, slot)
    val shape = aspect ?: (picture as? Picture.Ready)?.image?.let { it.width.toFloat() / it.height }
    val size =
        shape?.let { fitted(it, slot.width, slot.height) }?.let { (w, h) -> IntSize(w, h) } ?: slot
    val shadow = if (comic) COMIC_SHADOW else PAGE_SHADOW
    PageView(
        page = page,
        picture = picture,
        base = size,
        zoom = zoom,
        pictures = pictures,
        paper = !comic,
        description = stringResource(R.string.reader_page_alone, page + 1),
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
                .sized(size),
    )
}

/** The room around a spread, from the comic board. */
private val ROOM = 12.dp
