package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.BookList
import io.github.frankgrobbelaar.kendai.Layout
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.SortAndView
import io.github.frankgrobbelaar.kendai.SortBy
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiSheet
import io.github.frankgrobbelaar.kendai.ui.kit.Overline
import io.github.frankgrobbelaar.kendai.ui.kit.RadioRow
import io.github.frankgrobbelaar.kendai.ui.kit.Segmented
import io.github.frankgrobbelaar.kendai.ui.kit.SheetTitle
import io.github.frankgrobbelaar.kendai.ui.kit.TickBox

/**
 * The Sort and view sheet of the list of books [state] shows, while it's [open]; with no list
 * showing, it's closed for good ([onClose]).
 */
@Composable
internal fun SortAndViewSheet(
    state: LibraryUiState,
    open: Boolean,
    actions: SortActions,
    onClose: () -> Unit,
) {
    val list = state.bookList
    val close by rememberUpdatedState(onClose)
    LaunchedEffect(list) { if (list == null) close() }
    if (open && list != null) SortSheet(list, state.sortAndView, actions, onDismiss = onClose)
}

/**
 * [list]'s Sort and view sheet, as on the design's library board: what to order its books by,
 * covers or a list, and whether to show the books finished, where it can hide them. Its [choice]
 * changes at once, as [actions] set it.
 */
@Composable
fun SortSheet(
    list: BookList,
    choice: SortAndView,
    actions: SortActions,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val layouts = listOf(Layout.Covers, Layout.List)
    val layoutLabels = layouts.map { layoutName(it) }
    KendaiSheet(onDismiss = onDismiss, modifier = modifier) {
        Column(
            Modifier.fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SheetTitle(stringResource(R.string.sort_and_view))
            Column(Modifier.selectableGroup()) {
                Overline(stringResource(R.string.sort_by), Modifier.padding(bottom = 4.dp))
                list.sorts.forEach { sort ->
                    RadioRow(
                        label = sortName(sort),
                        selected = sort == choice.sort,
                        onClick = { actions.onSort(list, sort) },
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Overline(stringResource(R.string.view_label))
                Segmented(
                    count = layouts.size,
                    label = { layoutLabels[it] },
                    selected = layouts.indexOf(choice.layout),
                    onSelect = { actions.onLayout(list, layouts[it]) },
                )
            }
            if (list.hidesFinished) {
                CheckRow(
                    label = stringResource(R.string.show_finished),
                    checked = choice.finished,
                    onCheckedChange = { actions.onShowFinished(list, it) },
                )
            }
        }
    }
}

/** A choice that's on or off, its tick box after its name; the whole row is what's tapped. */
@Composable
private fun CheckRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        TickBox(checked)
    }
}

/** What [layout] is called, as Sort and view offers it. */
@Composable
internal fun layoutName(layout: Layout): String =
    stringResource(
        when (layout) {
            Layout.Covers -> R.string.view_covers
            Layout.List -> R.string.view_list
        }
    )

/** What [sort] is called, as Sort and view offers it. */
@Composable
internal fun sortName(sort: SortBy): String =
    stringResource(
        when (sort) {
            SortBy.SeriesOrder -> R.string.sort_series
            SortBy.LastRead -> R.string.sort_last_read
            SortBy.Title -> R.string.sort_title
            SortBy.Author -> R.string.sort_author
            SortBy.Added -> R.string.sort_added
            SortBy.Progress -> R.string.sort_progress
        }
    )

/** How a list sorted by [sort] says it is, as the search's count line does: "Sorted by title". */
@Composable
internal fun sortedBy(sort: SortBy): String =
    stringResource(
        when (sort) {
            SortBy.SeriesOrder -> R.string.sorted_series
            SortBy.LastRead -> R.string.sorted_last_read
            SortBy.Title -> R.string.sorted_title
            SortBy.Author -> R.string.sorted_author
            SortBy.Added -> R.string.sorted_added
            SortBy.Progress -> R.string.sorted_progress
        }
    )
