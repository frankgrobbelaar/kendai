package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.SortAndView
import io.github.frankgrobbelaar.kendai.SortBy
import io.github.frankgrobbelaar.kendai.ui.kit.BookCard
import io.github.frankgrobbelaar.kendai.ui.kit.EmptyState
import io.github.frankgrobbelaar.kendai.ui.kit.GroupTile
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton

/** A section's title, in Literata, ending with See all when it has [onSeeAll]. */
@Composable
internal fun Section(title: String, modifier: Modifier = Modifier, onSeeAll: (() -> Unit)? = null) {
    Row(
        modifier = modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (onSeeAll != null) {
            LinkButton(
                text = stringResource(R.string.see_all),
                onClick = onSeeAll,
                description = stringResource(R.string.see_all_described, title),
            )
        }
    }
}

/**
 * Home's lists, as on the design's Home board: the books being read, the groups pinned there, and
 * the books found most recently, each with See all but the groups, which [onMenu] asks about. Books
 * are tapped as [taps] says, and each list keeps to the [edges] but Continue reading's cards, which
 * scroll out to the screen's. In [columns], as on the Tablet library board, the pinned groups sit
 * beside Recently added.
 */
internal fun LazyListScope.homeLists(
    state: LibraryUiState,
    taps: BookTaps,
    organise: OrganiseActions,
    onMenu: (String) -> Unit,
    edges: Modifier,
    columns: Boolean,
) {
    val reading = state.reading.orEmpty()
    if (reading.isNotEmpty()) {
        item(key = "reading") {
            Section(
                title = stringResource(R.string.library_continue),
                modifier = edges,
                onSeeAll = { organise.onSeeAll(HomeList.ContinueReading) },
            )
        }
        item(key = "reading-row") {
            val select = stringResource(R.string.select)
            ReadingRow(
                books = reading,
                tapsOn = { Modifier.taps(taps, it, state.selectionOf(it), select) },
                selectionOf = state::selectionOf,
            )
        }
    }
    if (columns && state.pinned.isNotEmpty()) {
        // Twenty books at most, so they're laid out together rather than lazily.
        item(key = "pinned-and-recent") {
            PinnedBesideRecent(state, taps, organise, onMenu, edges)
        }
        return
    }
    if (state.pinned.isNotEmpty()) {
        item(key = "pinned") {
            Section(title = stringResource(R.string.library_pinned), modifier = edges)
        }
        items(state.pinned.chunked(PINNED_PER_ROW), key = { "pinned/${it.first().id}" }) {
            PinnedRow(
                groups = it,
                onOpen = organise.onOpenPinned,
                onMenu = onMenu,
                modifier = edges.padding(top = 4.dp, bottom = 10.dp),
            )
        }
    }
    item(key = "recent") {
        Section(
            title = stringResource(R.string.library_recent),
            modifier = edges,
            onSeeAll = { organise.onSeeAll(HomeList.RecentlyAdded) },
        )
    }
    items(state.recent.orEmpty(), key = { it.path }) {
        LibraryRow(it, taps, state.selectionOf(it), edges)
    }
}

/**
 * Home's pinned groups in a column beside Recently added's, as on the design's Tablet library
 * board, their titles in line.
 */
@Composable
private fun PinnedBesideRecent(
    state: LibraryUiState,
    taps: BookTaps,
    organise: OrganiseActions,
    onMenu: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val columns = Arrangement.spacedBy(COLUMN_GAP)
    Column(modifier.fillMaxWidth()) {
        Row(horizontalArrangement = columns, verticalAlignment = Alignment.CenterVertically) {
            Section(title = stringResource(R.string.library_pinned), Modifier.weight(1f))
            Section(
                title = stringResource(R.string.library_recent),
                modifier = Modifier.weight(1f),
                onSeeAll = { organise.onSeeAll(HomeList.RecentlyAdded) },
            )
        }
        Row(horizontalArrangement = columns) {
            Column(Modifier.weight(1f)) {
                state.pinned.chunked(PINNED_PER_ROW).forEach { groups ->
                    key(groups.first().id) {
                        PinnedRow(
                            groups = groups,
                            onOpen = organise.onOpenPinned,
                            onMenu = onMenu,
                            modifier = Modifier.padding(top = 4.dp, bottom = 10.dp),
                        )
                    }
                }
            }
            Column(Modifier.weight(1f)) {
                state.recent.orEmpty().forEach { book ->
                    key(book.path) { LibraryRow(book, taps, state.selectionOf(book)) }
                }
            }
        }
    }
}

/** How wide the window is from which Home's pinned groups sit beside Recently added: a tablet's. */
internal val COLUMNS_FROM = 600.dp

/** The room between Home's columns, as on the Tablet library board. */
private val COLUMN_GAP = 40.dp

/**
 * Home's Continue reading, as on the design's Home board: the books being read as cards in a row
 * that scrolls sideways, each tapped as [tapsOn] says, and chosen or not as [selectionOf] says. A
 * book read or marked lands first, and a row at its start stays there to show it.
 */
@Composable
internal fun ReadingRow(
    books: List<BookItem>,
    tapsOn: (BookItem) -> Modifier,
    selectionOf: (BookItem) -> Boolean?,
    modifier: Modifier = Modifier,
) {
    val state = rememberLazyListState()
    val first = books.firstOrNull()?.path
    val shownFirst = remember { mutableStateOf(first) }
    // A lazy row keeps the card it started with in place when one comes in ahead of it, so a row
    // at its start asks to stay there. It asks before the measure that brings the new card in, and
    // outside composition, which would otherwise recompose with every scroll.
    SideEffect {
        if (first != shownFirst.value) {
            shownFirst.value = first
            if (state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0) {
                state.requestScrollToItem(0)
            }
        }
    }
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        state = state,
        // The cards scroll out to the screen's edges, starting in line with the list.
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(books, key = { it.path }) { book ->
            BookCard(
                book = book,
                label = readingLabel(book),
                modifier = tapsOn(book).width(96.dp),
                selected = selectionOf(book),
            )
        }
    }
}

/**
 * A row of Home's pinned groups, two to a row as on the design's Home board: a tap opens one, and a
 * long press asks what to do with it.
 */
@Composable
internal fun PinnedRow(
    groups: List<GroupItem>,
    onOpen: (String) -> Unit,
    onMenu: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val options = stringResource(R.string.group_options)
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        groups.forEach { group ->
            GroupTile(
                name = group.name,
                detail = groupDetail(group),
                covers = group.covers,
                onClick = { onOpen(group.id) },
                onLongClick = { onMenu(group.id) },
                longPressLabel = options,
                modifier = Modifier.weight(1f),
            )
        }
        repeat(PINNED_PER_ROW - groups.size) { Spacer(Modifier.weight(1f)) }
    }
}

/** How many pinned groups Home shows in a row. */
internal const val PINNED_PER_ROW = 2

/**
 * One of Home's lists on a page of its own, after See all: every book in it, as [choice] arranges
 * them, as cards or rows, each tapped as [taps] says, and chosen or not as [selectionOf] says; or,
 * when they're all finished and [finishedHidden], a way to show them ([onShowFinishedBooks]).
 * Sorted again, as [sortedBy] says once they're in their new order, it shows them from the top.
 */
@Composable
internal fun SeeAllPage(
    list: HomeList,
    books: List<BookItem>,
    choice: SortAndView,
    sortedBy: SortBy?,
    finishedHidden: Boolean,
    taps: BookTaps,
    selectionOf: (BookItem) -> Boolean?,
    onShowFinishedBooks: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val select = stringResource(R.string.select)
    BookGrid(modifier, sortedBy = sortedBy) {
        if (books.isEmpty() && finishedHidden) allFinished(onShowFinishedBooks)
        if (books.isEmpty() && !finishedHidden) {
            item(key = "none", span = { GridItemSpan(maxLineSpan) }) {
                when (list) {
                    HomeList.ContinueReading ->
                        EmptyState(
                            icon = KendaiIcons.Library,
                            title = stringResource(R.string.reading_none_title),
                            body = stringResource(R.string.reading_none_body),
                            modifier = Modifier.padding(top = 48.dp),
                        )
                    HomeList.RecentlyAdded ->
                        EmptyState(
                            icon = KendaiIcons.Library,
                            title = stringResource(R.string.library_none_title),
                            body = stringResource(R.string.library_none_body),
                            modifier = Modifier.padding(top = 48.dp),
                        )
                }
            }
        }
        bookItems(
            books = books,
            layout = choice.layout,
            cover = { book ->
                BookCard(
                    book = book,
                    label =
                        when (list) {
                            HomeList.ContinueReading -> readingLabel(book)
                            HomeList.RecentlyAdded -> addedLabel(book)
                        },
                    modifier = Modifier.taps(taps, book, selectionOf(book), select),
                    selected = selectionOf(book),
                )
            },
            row = { book -> LibraryRow(book, taps, selectionOf(book)) },
        )
    }
}

/** The title of Home's [list], as its section and its own page say it. */
@Composable
internal fun listTitle(list: HomeList): String =
    when (list) {
        HomeList.ContinueReading -> stringResource(R.string.library_continue)
        HomeList.RecentlyAdded -> stringResource(R.string.library_recent)
    }

/**
 * How far through [book] is, as Continue reading says it: "Page 38 · 40%", or "61%"; or its format,
 * for a book marked as being read before it's ever opened.
 */
@Composable
private fun readingLabel(book: BookItem): String {
    val progress = book.progress ?: return book.format.label
    val page = progress.page
    return if (page != null) stringResource(R.string.reading_page, page, progress.percent)
    else stringResource(R.string.reader_percent, progress.percent)
}

/**
 * What Recently added's page says of [book] under its cover: how far through it is, or its format
 * if it's never been opened, then where it is: "12% · NAS".
 */
@Composable
private fun addedLabel(book: BookItem): String {
    val progress = book.progress
    val first =
        if (progress != null) stringResource(R.string.reader_percent, progress.percent)
        else book.format.label
    return listOfNotNull(first, book.where).joinToString(" · ")
}
