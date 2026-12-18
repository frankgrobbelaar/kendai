package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.ui.kit.BookCover
import io.github.frankgrobbelaar.kendai.ui.kit.BookRow
import io.github.frankgrobbelaar.kendai.ui.kit.BookTile
import io.github.frankgrobbelaar.kendai.ui.kit.EmptyState
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.ReadRule
import io.github.frankgrobbelaar.kendai.ui.kit.bookCountLabel
import io.github.frankgrobbelaar.kendai.ui.kit.ruleUnder
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners

/**
 * The views by author, series and kind, as on the design's series board: at the top, a row for
 * each, with three of its covers, how many books it has and how far through them the reader is; a
 * tap opens its page ([onOpen], with the view it's in), with its books as the view's sort and view
 * lays them out, a series' with their numbers; or, when they're all finished and hidden, a way to
 * show them ([onShowFinishedBooks]).
 */
@Composable
internal fun CategoryView(
    state: LibraryUiState,
    taps: BookTaps,
    onOpen: (LibraryView, String) -> Unit,
    onShowFinishedBooks: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shelf = state.categories ?: return
    val numbered = state.view == LibraryView.Series
    if (shelf.open == null) {
        CategoryRows(shelf.rows, state.view, onOpen, modifier)
    } else {
        val select = stringResource(R.string.select)
        val tapsOn = { book: BookItem ->
            Modifier.taps(taps, book, state.selectionOf(book), select)
        }
        BookGrid(modifier, sortedBy = shelf.sortedBy, top = 4.dp) {
            // Every author, series and kind has books, so with none shown, they're all finished.
            if (shelf.books.isEmpty()) allFinished(onShowFinishedBooks)
            bookItems(
                books = shelf.books,
                layout = state.sortAndView.layout,
                cover = {
                    BookTile(
                        book = it,
                        modifier = tapsOn(it),
                        selected = state.selectionOf(it),
                        title = if (numbered) numberedTitle(it) else it.title,
                    )
                },
                row = {
                    BookRow(
                        book = it,
                        modifier = tapsOn(it),
                        selected = state.selectionOf(it),
                        title = if (numbered) numberedTitle(it) else it.title,
                    )
                },
            )
        }
    }
}

/** A row for each author, series or kind in [view]; or, with none, why. */
@Composable
private fun CategoryRows(
    rows: List<CategoryItem>,
    view: LibraryView,
    onOpen: (LibraryView, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val numbered = view == LibraryView.Series
    val state = rememberLazyListState()
    // So an author, series or kind that a look finds sorting first comes in above the screen, and
    // a list at its top moves up to show it.
    LaunchedEffect(state) {
        keepAtTop(
            position = {
                val key =
                    state.layoutInfo.visibleItemsInfo
                        .firstOrNull { it.index == state.firstVisibleItemIndex }
                        ?.key
                Triple(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset, key)
            },
            toTop = { state.requestScrollToItem(0) },
        )
    }
    LazyColumn(
        modifier.fillMaxSize(),
        state = state,
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 16.dp),
    ) {
        if (rows.isEmpty()) {
            item(key = "none") {
                // Every book has an author or none, and a kind; but a book needn't be in a series.
                if (numbered) {
                    EmptyState(
                        icon = KendaiIcons.Library,
                        title = stringResource(R.string.series_none_title),
                        body = stringResource(R.string.series_none_body),
                        modifier = Modifier.fillParentMaxSize(),
                    )
                } else {
                    EmptyState(
                        icon = KendaiIcons.Library,
                        title = stringResource(R.string.library_none_title),
                        body = stringResource(R.string.library_none_body),
                        modifier = Modifier.fillParentMaxSize(),
                    )
                }
            }
        }
        items(rows, key = { "row/${it.key}" }) { row ->
            CategoryRow(row, numbered, onOpen = { onOpen(view, row.key) })
        }
    }
}

/**
 * An author, a series or a kind, as the design's series board draws a series: three covers, its
 * name, who wrote a series and how many books it has, then how many are finished and which is being
 * read, or how many aren't started, over how far through them the reader is.
 */
@Composable
private fun CategoryRow(
    item: CategoryItem,
    numbered: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val small = MaterialTheme.typography.bodySmall
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .ruleUnder()
                .clickable(role = Role.Button, onClick = onOpen)
                .padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CoverStack(item.covers)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = categoryName(item.name),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = categoryDetail(item, numbered),
                style = small,
                color = colors.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = categoryStatus(item, numbered),
                style = small,
                color = colors.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            ReadRule(item.progress, Modifier.padding(top = 4.dp))
        }
    }
}

/** Up to three covers, the first in front, each behind it up and to the right of the one before. */
@Composable
private fun CoverStack(books: List<BookItem>, modifier: Modifier = Modifier) {
    // E-ink draws no shadows.
    val lifted = if (Washi.eink) Modifier else Modifier.shadow(3.dp, WashiCorners.Cover)
    Box(modifier.size(width = 70.dp, height = 92.dp)) {
        for (depth in books.indices.reversed()) {
            BookCover(
                book = books[depth],
                modifier =
                    Modifier.offset(x = (7 * depth).dp, y = (12 - 6 * depth).dp)
                        .size(width = 52.dp, height = 78.dp)
                        .then(if (depth == 0) lifted else Modifier),
            )
        }
    }
}

/** What an author, a series or a kind is called. */
@Composable
internal fun categoryName(name: CategoryName): String =
    when (name) {
        is CategoryName.Named -> name.text
        CategoryName.NoAuthor -> stringResource(R.string.authors_none)
        is CategoryName.OfKind -> kindName(name.kind)
    }

/** "Books", "Comics", "Guides" or "Documents", as the view by kind and the kind filter say. */
@Composable
internal fun kindName(kind: BookKind): String =
    stringResource(
        when (kind) {
            BookKind.Book -> R.string.kinds_books
            BookKind.Comic -> R.string.kinds_comics
            BookKind.Guide -> R.string.kinds_guides
            BookKind.Document -> R.string.kinds_documents
        }
    )

/**
 * How many books [item] has; for a series, as on the design's series board, its author's name
 * before them, or else what kind they are: "Winsor McCay · 3 volumes", "Guides · 9 parts".
 */
@Composable
private fun categoryDetail(item: CategoryItem, numbered: Boolean): String {
    val books = categoryCount(item.count.kind, item.count.books, series = numbered)
    if (!numbered) return books
    val kind = item.count.kind?.takeIf { it != BookKind.Book }
    val by = item.by.ifEmpty { kind?.let { kindName(it) }.orEmpty() }
    return listOf(by, books).filter { it.isNotEmpty() }.joinToString(" · ")
}

/**
 * [count] books, all of [kind] if it's known, as an author's, a series' or a kind's row counts
 * them: "20 comics"; a [series]' as on the design's series board, its volumes if they're comics, or
 * its parts if they're guides or documents.
 */
@Composable
internal fun categoryCount(kind: BookKind?, count: Int, series: Boolean): String =
    if (series) {
        pluralStringResource(
            when (kind) {
                BookKind.Comic -> R.plurals.count_volumes
                BookKind.Guide,
                BookKind.Document -> R.plurals.count_parts
                BookKind.Book,
                null -> R.plurals.count_books
            },
            count,
            count,
        )
    } else {
        bookCountLabel(BookCount(count, kind))
    }

/**
 * How many of [item]'s books are finished, then the one being read, its title strong, or else how
 * many aren't started: "4 finished · reading 5. The Hound of the Baskervilles".
 */
@Composable
private fun categoryStatus(item: CategoryItem, numbered: Boolean): AnnotatedString {
    val finished =
        if (item.finished == 0) null
        else pluralStringResource(R.plurals.count_finished, item.finished, item.finished)
    val reading = item.reading?.let { if (numbered) numberedTitle(it) else it.title }
    val next =
        when {
            reading != null -> stringResource(R.string.category_reading, reading)
            item.fresh > 0 ->
                pluralStringResource(R.plurals.count_not_started, item.fresh, item.fresh)
            else -> null
        }
    val line = listOfNotNull(finished, next).joinToString(" · ")
    val strong =
        SpanStyle(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
    return buildAnnotatedString {
        append(line)
        val start = if (reading == null) -1 else line.lastIndexOf(reading)
        if (start >= 0) addStyle(strong, start, start + reading.orEmpty().length)
    }
}

/**
 * [book]'s title after its number in its series, if it has one: "5. The Hound of the Baskervilles".
 */
@Composable
internal fun numberedTitle(book: BookItem): String {
    val number = book.seriesNumber.trim()
    return if (number.isEmpty()) book.title
    else stringResource(R.string.series_numbered, number, book.title)
}
