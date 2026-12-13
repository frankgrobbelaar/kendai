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
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.books.PageBox
import io.github.frankgrobbelaar.kendai.books.fitted
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.ui.reader.PageTurn
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Pages turned one spread at a time, as on the design's comic board: each spread as big as fits, a
 * page alone or two side by side, with the cover alone; right to left for manga. Swiping turns, or
 * in e-ink, where pages don't slide, a swipe turns at once. Pinching or double-tapping zooms. A
 * PDF's [marks] are on its pages, and a tap on one of its [links] goes to [onLink] for a link to a
 * page, not to [onTap].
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
    marks: PageMarks,
    links: PageLinks,
    onMove: (place: PagePlace, showing: IntRange) -> Unit,
    onTap: (PageTurn?) -> Unit,
    onLink: (page: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spreads = remember(pages, twoPages) { Spreads(pages, twoPages) }
    LayOutOnApply(state, spreads) { state.layOut(spreads) }
    SideEffect {
        state.rightToLeft = rightToLeft
        state.eink = eink
    }
    val move by rememberUpdatedState(onMove)
    LaunchedEffect(state, spreads) {
        snapshotFlow { state.pager.currentPage }
            .distinctUntilChanged()
            .collect { spread ->
                // Each spread is shown whole as it's turned to, so that's the place kept.
                state.resetZoom()
                val pages = spreads.pagesOf(spread)
                move(PagePlace(page = pages.first), pages)
            }
    }
    val swipe = if (eink) state::turn else null
    HorizontalPager(
        state = state.pager,
        modifier =
            modifier
                .fillMaxSize()
                // A zoomed-in page stays above the footer's strip.
                .clipToBounds()
                .onSizeChanged { state.box = it }
                .pinchToZoom(state)
                .dragToPan(state, state::canPan, state::panBy)
                .pageTaps(state, onTap, swipe),
        reverseLayout = rightToLeft,
        beyondViewportPageCount = 1,
        userScrollEnabled = !eink,
        key = { spreads.pagesOf(it).first },
    ) { spread ->
        val current = spread == state.pager.currentPage
        Spread(
            pages = spreads.pagesOf(spread),
            twoPages = twoPages,
            rightToLeft = rightToLeft,
            state = state.takeIf { current },
            aspects = aspects,
            pictures = pictures,
            comic = comic,
            shadows = !eink,
            marks = marks,
            links = links,
            onLink = onLink,
        )
    }
}

/**
 * One spread, as big as fits with a little room around it: a page alone in the middle, or two
 * meeting at the spine. The spread being read zooms as [state] has it; the others don't.
 */
@Composable
private fun Spread(
    pages: IntRange,
    twoPages: Boolean,
    rightToLeft: Boolean,
    state: TurningPagesState?,
    aspects: ImmutableList<Float>?,
    pictures: PagePictures,
    comic: Boolean,
    shadows: Boolean,
    marks: PageMarks,
    links: PageLinks,
    onLink: (page: Int) -> Unit,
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
                if (twoPages) constraints.maxWidth / 2 else constraints.maxWidth,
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
                        marks = marks.on(page),
                        links = links,
                        onLink = onLink,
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
    marks: List<PageBox>,
    links: PageLinks,
    onLink: (page: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val picture by rememberPicture(pictures, page, slot)
    val pageLinks by rememberLinks(links, page)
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
        marks = marks,
        links = pageLinks,
        onLink = onLink,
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
