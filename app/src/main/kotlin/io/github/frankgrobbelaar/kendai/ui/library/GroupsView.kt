package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.Layout
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ui.kit.BookRow
import io.github.frankgrobbelaar.kendai.ui.kit.BookTile
import io.github.frankgrobbelaar.kendai.ui.kit.EmptyState
import io.github.frankgrobbelaar.kendai.ui.kit.FolderRow
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.Overline
import io.github.frankgrobbelaar.kendai.ui.kit.RuleButton
import io.github.frankgrobbelaar.kendai.ui.kit.bookCountLabel

/**
 * The groups view, as on the design's Organise board: at its top, the groups pinned to Home and the
 * others there, then New group; inside a group, the way down to it, its groups and its own books,
 * as a group's sort and view lays them out, with [onShowFinishedBooks] when they're all finished
 * and hidden, under its groups if it has any, then those of its own books that are missing.
 */
@Composable
internal fun GroupsView(
    state: LibraryUiState,
    taps: BookTaps,
    groupTaps: GroupTaps,
    onShowFinishedBooks: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shelf = state.groupShelf ?: return
    val group = shelf.group
    if (group == null) {
        GroupsTop(shelf, groupTaps, modifier)
    } else {
        val select = stringResource(R.string.select)
        val tapsOn = { book: BookItem ->
            Modifier.taps(taps, book, state.selectionOf(book), select)
        }
        // The missing book whose sheet is open, by its fingerprint.
        var missing by rememberSaveable { mutableStateOf<String?>(null) }
        Column(modifier.fillMaxSize()) {
            GroupCrumbs(shelf.crumbs, groupTaps.onOpen)
            BookGrid(sortedBy = shelf.sortedBy) {
                if (shelf.bare && !shelf.finishedHidden) {
                    wide(key = "empty") {
                        EmptyState(
                            icon = KendaiIcons.Folder,
                            title = stringResource(R.string.group_empty_title, group.name),
                            body = stringResource(R.string.group_empty_body),
                            modifier = Modifier.padding(top = 48.dp),
                        )
                    }
                }
                if (shelf.groups.isNotEmpty()) {
                    wide(key = "inside") { GroupOverline(stringResource(R.string.groups_inside)) }
                    items(
                        shelf.groups,
                        key = { "group/${it.id}" },
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
                        GroupRow(it, groupTaps)
                    }
                }
                ownBooks(
                    shelf = shelf,
                    layout = state.sortAndView.layout,
                    tile = { BookTile(it, tapsOn(it), state.selectionOf(it)) },
                    row = { BookRow(it, tapsOn(it), state.selectionOf(it)) },
                    onShowFinishedBooks = onShowFinishedBooks,
                    onMissing = { missing = it.book.fingerprint },
                )
            }
        }
        missing?.let { open ->
            MissingQuestion(open, shelf, state.seeking, groupTaps.missing) { missing = null }
        }
    }
}

/**
 * The open group's own books, under its groups if it has any, as [layout] lays them out, as [tile]s
 * or [row]s, saying when they're all finished and hidden ([onShowFinishedBooks]), then those
 * missing, each of which opens its sheet ([onMissing]).
 */
private fun LazyGridScope.ownBooks(
    shelf: GroupShelf,
    layout: Layout,
    tile: @Composable (BookItem) -> Unit,
    row: @Composable (BookItem) -> Unit,
    onShowFinishedBooks: () -> Unit,
    onMissing: (MissingBook) -> Unit,
) {
    val group = shelf.group ?: return
    val hidden = shelf.finishedHidden
    val listed = shelf.books.isNotEmpty() || shelf.missing.isNotEmpty()
    if (listed || (hidden && !shelf.bare)) {
        wide(key = "books") {
            GroupOverline(
                text = stringResource(R.string.groups_in, group.name),
                modifier = if (shelf.groups.isEmpty()) Modifier else Modifier.padding(top = 10.dp),
            )
        }
    }
    if (hidden) allFinished(onShowFinishedBooks, top = if (shelf.bare) 48.dp else 16.dp)
    bookItems(books = shelf.books, layout = layout, cover = tile, row = row)
    missingItems(shelf.missing, layout, afterBooks = shelf.books.isNotEmpty(), onOpen = onMissing)
}

/** An item across the whole of a [BookGrid]. */
private fun LazyGridScope.wide(key: String, content: @Composable () -> Unit) {
    item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }
}

/** What a tap in the groups view does: opens a group, or the view's top for null, or asks. */
internal class GroupTaps(
    val onOpen: (String?) -> Unit,
    /** Asks what to do with the group with this id. */
    val onMenu: (String) -> Unit,
    /** Asks for a new group's name. */
    val onNew: () -> Unit,
    /** What's done about a book missing from the group open. */
    val missing: MissingActions = MissingActions(),
)

/** The groups view's top: the groups pinned to Home, the others there, and New group. */
@Composable
private fun GroupsTop(shelf: GroupShelf, taps: GroupTaps, modifier: Modifier = Modifier) {
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 16.dp),
    ) {
        if (shelf.pinned.isEmpty() && shelf.groups.isEmpty()) {
            item(key = "none") {
                EmptyState(
                    icon = KendaiIcons.Folder,
                    title = stringResource(R.string.groups_none_title),
                    body = stringResource(R.string.groups_none_body),
                    modifier = Modifier.fillParentMaxSize(),
                ) {
                    NewGroupButton(taps.onNew)
                }
            }
            return@LazyColumn
        }
        if (shelf.pinned.isNotEmpty()) {
            item(key = "pinned") { PinnedOverline() }
            items(shelf.pinned, key = { "pinned/${it.id}" }) { GroupRow(it, taps) }
            if (shelf.groups.isNotEmpty()) {
                item(key = "other") {
                    GroupOverline(
                        stringResource(R.string.groups_other),
                        Modifier.padding(top = 10.dp),
                    )
                }
            }
        }
        items(shelf.groups, key = { "group/${it.id}" }) { GroupRow(it, taps) }
        item(key = "new") {
            Column(
                Modifier.padding(top = 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                NewGroupButton(taps.onNew, Modifier.fillMaxWidth())
                Text(
                    text = stringResource(R.string.groups_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun NewGroupButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    RuleButton(
        text = stringResource(R.string.groups_new),
        onClick = onClick,
        icon = KendaiIcons.Add,
        modifier = modifier,
    )
}

/** A group in the groups view: a tap opens it, and a long press asks what to do with it. */
@Composable
private fun GroupRow(group: GroupItem, taps: GroupTaps, modifier: Modifier = Modifier) {
    FolderRow(
        name = group.name,
        detail = groupDetail(group, withReading = true),
        modifier =
            modifier.combinedClickable(
                onLongClickLabel = stringResource(R.string.group_options),
                onLongClick = { taps.onMenu(group.id) },
                onClick = { taps.onOpen(group.id) },
            ),
    ) {
        Icon(
            KendaiIcons.Chevron,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** "Pinned to home", after a seal pin. */
@Composable
private fun PinnedOverline(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.padding(top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            KendaiIcons.Pin,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(14.dp),
        )
        Overline(stringResource(R.string.groups_pinned))
    }
}

/** A part of the groups view: its name, with room above it. */
@Composable
private fun GroupOverline(text: String, modifier: Modifier = Modifier) {
    Overline(text, modifier.padding(top = 8.dp, bottom = 4.dp))
}

/** "Groups › Games › Starfall Tactics", each step but the last a way back up. */
@Composable
private fun GroupCrumbs(
    crumbs: List<GroupItem>,
    onOpen: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodySmall
    val steps =
        listOf(stringResource(R.string.library_groups) to null) + crumbs.map { it.name to it.id }
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState(), reverseScrolling = true)
                .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        steps.forEachIndexed { index, (name, id) ->
            val last = index == steps.lastIndex
            if (index > 0) Text(text = "›", style = style, color = colors.onSurfaceVariant)
            Text(
                text = name,
                style = style,
                color = if (last) colors.onSurface else colors.onSurfaceVariant,
                fontWeight = if (last) FontWeight.Bold else null,
                modifier =
                    if (last) Modifier else Modifier.clickable(role = Role.Button) { onOpen(id) },
            )
        }
    }
}

/**
 * What [group] holds: "3 groups · 22 guides", the books in the groups inside it too, and, as the
 * groups view's rows say [withReading], how many are being read and how many are finished.
 */
@Composable
internal fun groupDetail(group: GroupItem, withReading: Boolean = false): String {
    val groups =
        if (group.groups == 0) null
        else pluralStringResource(R.plurals.count_groups, group.groups, group.groups)
    val books = if (group.count.books == 0 && groups != null) null else bookCountLabel(group.count)
    val reading =
        if (!withReading || group.reading == 0) null
        else pluralStringResource(R.plurals.count_reading, group.reading, group.reading)
    val finished =
        if (!withReading || group.finished == 0) null
        else pluralStringResource(R.plurals.count_finished, group.finished, group.finished)
    return listOfNotNull(groups, books, reading, finished).joinToString(" · ")
}
