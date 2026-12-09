package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.compose.foundation.gestures.rememberScrollable2DState
import androidx.compose.foundation.gestures.scrollable2D
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.books.PdfFound
import io.github.frankgrobbelaar.kendai.places.Fit
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.ui.reader.PageTurn
import kotlin.math.roundToInt
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * A PDF's pages down the screen on the desk, as on the design's PDF board: white pages fitted to
 * the width with a little room around them, or so each fits whole, in pairs side by side when
 * [twoPages]. Pinching or double-tapping zooms; dragging scrolls, and pans while zoomed in. Moves
 * are reported with [onMove], and taps go to [onTap]. The words [found] that the reader went to are
 * marked on their page.
 */
@Composable
internal fun ScrollingPages(
    state: ScrollingPagesState,
    aspects: ImmutableList<Float>,
    fit: Fit,
    twoPages: Boolean,
    pictures: PagePictures,
    shadows: Boolean,
    found: PdfFound?,
    onMove: (place: PagePlace, showing: IntRange) -> Unit,
    onTap: (PageTurn?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val cutout = WindowInsets.displayCutout.getTop(density)
    val move by rememberUpdatedState(onMove)
    // One drag both scrolls and pans, so a zoomed-in page can be moved any way at once.
    val drag = rememberScrollable2DState { delta ->
        Offset(-state.panBy(-delta.x), -state.list.dispatchRawDelta(-delta.y))
    }
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .clipToBounds()
            .pinchToZoom(state)
            .scrollable2D(drag)
            .pageTaps(state, onTap)
    ) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val column =
            remember(aspects, fit, twoPages, width, height, cutout) {
                with(density) {
                    PageColumn(
                        aspects = aspects,
                        spreads = Spreads(aspects.size, twoPages),
                        fit = fit,
                        width = width,
                        height = height,
                        side = SIDE.toPx(),
                        gap = GAP.toPx(),
                        top = TOP.toPx() + cutout,
                        bottom = GAP.toPx(),
                    )
                }
            }
        LayOutOnApply(state, column) { state.layOut(column) }
        LaunchedEffect(state, column) {
            snapshotFlow { state.place() to state.showing() }
                .distinctUntilChanged()
                .collect { (place, showing) ->
                    if (place != null && showing != null) move(place, showing)
                }
        }
        LazyColumn(
            state = state.list,
            modifier = Modifier.fillMaxSize().zoomedAcross(state),
            // The drag above scrolls the list.
            userScrollEnabled = false,
            contentPadding =
                with(density) {
                    PaddingValues(top = column.top.toDp(), bottom = column.bottom.toDp())
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            items(count = column.rows, key = { column.spreads.pagesOf(it).first }) { row ->
                PageRow(column, row, state, pictures, shadows, found)
            }
        }
    }
}

/**
 * One row of pages, at the zoomed size, with the gap below it but for the last; sized as it's laid
 * out, so zooming doesn't compose the pages again.
 */
@Composable
private fun PageRow(
    column: PageColumn,
    row: Int,
    state: ScrollingPagesState,
    pictures: PagePictures,
    shadows: Boolean,
    found: PdfFound?,
) {
    val last = row == column.rows - 1
    Box(
        Modifier.layout { measurable, _ ->
            val zoom = state.zoom
            val width = (column.width * zoom).roundToInt()
            val rowHeight = (column.rowHeight(row) * zoom).roundToInt()
            val height = rowHeight + if (last) 0 else column.gapAt(zoom).roundToInt()
            val placeable = measurable.measure(Constraints.fixed(width, rowHeight))
            layout(width, height) { placeable.place(0, 0) }
        }
    ) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Center) {
            for (page in column.spreads.pagesOf(row)) {
                val base =
                    IntSize(
                        column.pageWidth(page).roundToInt().coerceAtLeast(1),
                        column.rowHeight(row).roundToInt().coerceAtLeast(1),
                    )
                val picture by rememberPicture(pictures, page, base)
                PageView(
                    page = page,
                    picture = picture,
                    base = base,
                    zoom = { state.zoom },
                    pictures = pictures,
                    paper = true,
                    description = stringResource(R.string.reader_page_alone, page + 1),
                    marks = found.boxesOn(page),
                    modifier =
                        Modifier.then(if (shadows) Modifier.pageShadow(PAGE_SHADOW) else Modifier)
                            .layout { measurable, _ ->
                                val zoom = state.zoom
                                val width = (column.pageWidth(page) * zoom).roundToInt()
                                val height = (column.rowHeight(row) * zoom).roundToInt()
                                val placeable = measurable.measure(Constraints.fixed(width, height))
                                layout(width, height) { placeable.place(0, 0) }
                            },
                )
            }
        }
    }
}

/** Lays the list out as wide as the zoomed pages, and shows the part of it the pan has got to. */
private fun Modifier.zoomedAcross(state: ScrollingPagesState): Modifier =
    layout { measurable, constraints ->
        val wide = (constraints.maxWidth * state.zoom).roundToInt()
        val placeable = measurable.measure(constraints.copy(minWidth = wide, maxWidth = wide))
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeable.place(-state.panX.roundToInt(), 0)
        }
    }

/** The room at the sides of the pages, between them, and above the first, from the board. */
private val SIDE = 10.dp
private val GAP = 10.dp
private val TOP = 12.dp
