package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.Layout
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.SortBy
import io.github.frankgrobbelaar.kendai.ui.kit.BookRow
import io.github.frankgrobbelaar.kendai.ui.kit.EmptyState
import io.github.frankgrobbelaar.kendai.ui.kit.InkButton
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons

/**
 * A list of books, as on the design's Sort and view board: as many columns of covers as fit, three
 * on a phone, with what isn't a cover across them, [top] room above it all. Sorted again, as
 * [sortedBy] says once its books are in their new order, it shows them from the top; and at its
 * top, it stays there as a folder or book comes in above the first.
 */
@Composable
internal fun BookGrid(
    modifier: Modifier = Modifier,
    sortedBy: SortBy? = null,
    state: LazyGridState = rememberLazyGridState(),
    top: Dp = 0.dp,
    content: LazyGridScope.() -> Unit,
) {
    val shownSortedBy = remember { mutableStateOf(sortedBy) }
    // A grid keeps the book that was first in view where it is, wherever a new order puts it, so a
    // list sorted again asks for its top. It asks as the books come in their new order, a moment
    // after the choice, before the measure that brings them in. A new layout, the library's
    // changes and coming back from a book keep the order, and so where the list was.
    SideEffect {
        if (sortedBy != shownSortedBy.value) {
            if (sortedBy != null && shownSortedBy.value != null) state.requestScrollToItem(0)
            shownSortedBy.value = sortedBy
        }
    }
    // So a folder or book that comes in before the first in view, as a look finds one, goes in
    // above it, out of sight: a list at its top moves up to show it.
    LaunchedEffect(state) { state.keepAtTop() }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 96.dp),
        modifier = modifier.fillMaxSize(),
        state = state,
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = top, bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        content = content,
    )
}

/** Keeps the grid at its top while it's there; see [keepAtTop]. */
private suspend fun LazyGridState.keepAtTop() =
    keepAtTop(
        position = {
            val key =
                layoutInfo.visibleItemsInfo.firstOrNull { it.index == firstVisibleItemIndex }?.key
            Triple(firstVisibleItemIndex, firstVisibleItemScrollOffset, key)
        },
        toTop = { requestScrollToItem(0) },
    )

/**
 * Keeps a lazy list at its top while it's there. Laid out with the item that was first still first
 * in view, at the top of the screen, but no longer the first item, something's come in above it,
 * and [toTop] moves up to show it. Laid out anywhere else, it's been scrolled from its top.
 * [position] is the index of the first item in view, its scroll offset and its key.
 */
internal suspend fun keepAtTop(position: () -> Triple<Int, Int, Any?>, toTop: () -> Unit) {
    // The item first at the top, by its key, while it's there.
    var first: Any? = null
    snapshotFlow(position).collect { (index, offset, key) ->
        when {
            offset == 0 && index == 0 -> first = key
            offset == 0 && key != null && key == first -> toTop()
            else -> first = null
        }
    }
}

/**
 * [books] as [layout] lays them out in a [BookGrid]: a [cover] each, with room above the first line
 * and under each, or a [row] each across the grid. Each is known by its file.
 */
internal fun LazyGridScope.bookItems(
    books: List<BookItem>,
    layout: Layout,
    cover: @Composable (BookItem) -> Unit,
    row: @Composable (BookItem) -> Unit,
) {
    when (layout) {
        Layout.Covers -> {
            if (books.isNotEmpty()) {
                item(key = "gap", span = { GridItemSpan(maxLineSpan) }) {
                    Spacer(Modifier.height(14.dp))
                }
            }
            items(books, key = { "book/${it.path}" }) {
                Box(Modifier.padding(bottom = 18.dp)) { cover(it) }
            }
        }
        Layout.List ->
            items(books, key = { "book/${it.path}" }, span = { GridItemSpan(maxLineSpan) }) {
                row(it)
            }
    }
}

/**
 * Why a list that has books shows none: every one of them is finished, and finished books are
 * hidden here, which [onShow] stops. It's [top] under what's over it.
 */
internal fun LazyGridScope.allFinished(onShow: () -> Unit, top: Dp = 48.dp) {
    item(key = "finished", span = { GridItemSpan(maxLineSpan) }) {
        EmptyState(
            icon = KendaiIcons.EyeOff,
            title = stringResource(R.string.finished_hidden_title),
            body = stringResource(R.string.finished_hidden_body),
            modifier = Modifier.padding(top = top),
        ) {
            InkButton(text = stringResource(R.string.show_finished), onClick = onShow)
        }
    }
}

/**
 * A book in one of the library's lists, as [BookRow], tapped as [taps] says, [selected] or not
 * while books are being chosen; null when they aren't, when it ends with More, as the design's rows
 * do, for the actions sheet for this book alone.
 */
@Composable
internal fun LibraryRow(
    book: BookItem,
    taps: BookTaps,
    selected: Boolean?,
    modifier: Modifier = Modifier,
    title: String = book.title,
) {
    val select = stringResource(R.string.select)
    BookRow(book, modifier.taps(taps, book, selected, select), selected, title) {
        if (selected == null) {
            IconButton(onClick = { taps.onMore(book) }) {
                Icon(
                    KendaiIcons.More,
                    contentDescription = stringResource(R.string.more_for, book.title),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
