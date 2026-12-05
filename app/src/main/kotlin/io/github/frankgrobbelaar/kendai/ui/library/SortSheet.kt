package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.Layout
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.SortAndView
import io.github.frankgrobbelaar.kendai.SortBy
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiSheet
import io.github.frankgrobbelaar.kendai.ui.kit.Overline
import io.github.frankgrobbelaar.kendai.ui.kit.RadioRow
import io.github.frankgrobbelaar.kendai.ui.kit.Segmented

/**
 * The folder view's Sort and view sheet, as on the design's library board: what to order books by,
 * and covers or a list. A choice applies at once.
 */
@Composable
fun SortSheet(
    choice: SortAndView,
    onSort: (SortBy) -> Unit,
    onLayout: (Layout) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sorts = SortBy.entries
    val sortLabels =
        listOf(
            stringResource(R.string.sort_title),
            stringResource(R.string.sort_author),
            stringResource(R.string.sort_added),
        )
    val layouts = listOf(Layout.Covers, Layout.List)
    val layoutLabels =
        listOf(stringResource(R.string.view_covers), stringResource(R.string.view_list))
    KendaiSheet(onDismiss = onDismiss, modifier = modifier) {
        Column(
            Modifier.fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.sort_and_view),
                style = MaterialTheme.typography.titleLarge,
            )
            Column(Modifier.selectableGroup()) {
                Overline(stringResource(R.string.sort_by), Modifier.padding(bottom = 4.dp))
                sorts.forEachIndexed { index, sort ->
                    RadioRow(
                        label = sortLabels[index],
                        selected = sort == choice.sort,
                        onClick = { onSort(sort) },
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Overline(stringResource(R.string.view_label))
                Segmented(
                    count = layouts.size,
                    label = { layoutLabels[it] },
                    selected = layouts.indexOf(choice.layout),
                    onSelect = { onLayout(layouts[it]) },
                )
            }
        }
    }
}
