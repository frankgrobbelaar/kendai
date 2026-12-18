package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.books.OutlineEntry
import io.github.frankgrobbelaar.kendai.books.fitted
import io.github.frankgrobbelaar.kendai.ui.reader.ContentsRow
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import kotlinx.collections.immutable.ImmutableList

/**
 * A PDF's pages as thumbnails, three across, as on the design's long-PDF board: opening on the page
 * being read, which is ringed in the seal.
 */
@Composable
internal fun PageGrid(
    aspects: ImmutableList<Float>,
    current: Int,
    pictures: PagePictures,
    onGo: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val grid =
        rememberLazyGridState(
            initialFirstVisibleItemIndex = ((current / COLUMNS - 1) * COLUMNS).coerceAtLeast(0)
        )
    LazyVerticalGrid(
        columns = GridCells.Fixed(COLUMNS),
        state = grid,
        modifier = modifier,
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(count = aspects.size, key = { it }) { page ->
            Thumbnail(
                page = page,
                aspect = aspects[page],
                here = page == current,
                pictures = pictures,
                onClick = { onGo(page) },
            )
        }
    }
}

/** A page's thumbnail, with its number under it. */
@Composable
private fun Thumbnail(
    page: Int,
    aspect: Float,
    here: Boolean,
    pictures: PagePictures,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val eink = Washi.eink
    val description =
        if (here) {
            stringResource(R.string.reader_page_here, page + 1)
        } else {
            stringResource(R.string.reader_page_alone, page + 1)
        }
    Column(
        modifier =
            modifier.clickable(onClick = onClick).clearAndSetSemantics {
                contentDescription = description
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        BoxWithConstraints(
            Modifier.fillMaxWidth().height(THUMBNAIL_HEIGHT),
            contentAlignment = Alignment.Center,
        ) {
            val (width, height) = fitted(aspect, constraints.maxWidth, constraints.maxHeight)
            val box = IntSize(width, height)
            val picture by rememberPicture(pictures, page, box)
            val image = (picture as? Picture.Ready)?.image
            val edge =
                when {
                    here -> Modifier.border(2.dp, colors.primary)
                    // A shadow is grey, which ghosts on e-ink: a black line edges the page there.
                    eink -> Modifier.border(1.dp, colors.outline)
                    else -> Modifier.pageShadow(PAGE_SHADOW)
                }
            Box(edge.sized(box).background(Color.White)) {
                if (image != null) {
                    Image(bitmap = image, contentDescription = null, Modifier.matchParentSize())
                }
            }
        }
        Text(
            text = (page + 1).toString(),
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
            fontWeight = if (here) FontWeight.Bold else FontWeight.SemiBold,
            color = if (here) colors.primary else colors.onSurfaceVariant,
        )
    }
}

/** A PDF's outline, with the line you're in marked; [onGo] goes to a line's page. */
@Composable
internal fun OutlineList(
    outline: ImmutableList<OutlineEntry>,
    current: Int,
    onGo: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (outline.isEmpty()) {
        Text(
            text = stringResource(R.string.reader_no_outline),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier.padding(20.dp),
        )
        return
    }
    val here = outlineLineAt(outline, current)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (here - 2).coerceAtLeast(0))
    LazyColumn(
        state = list,
        modifier = modifier,
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
    ) {
        itemsIndexed(outline) { index, entry ->
            ContentsRow(
                title = entry.title,
                depth = entry.depth,
                page = entry.page + 1,
                herePage = (current + 1).takeIf { index == here },
                onClick = { onGo(entry.page) },
            )
        }
    }
}

private const val COLUMNS = 3
private val THUMBNAIL_HEIGHT = 122.dp

/**
 * The line of [outline] you're in on page [current]: the first that starts on that page, as you've
 * just reached it, or else the last that starts before it; -1 before the first line.
 */
internal fun outlineLineAt(outline: List<OutlineEntry>, current: Int): Int {
    val onPage = outline.indexOfFirst { it.page == current }
    return if (onPage >= 0) onPage else outline.indexOfLast { it.page < current }
}
