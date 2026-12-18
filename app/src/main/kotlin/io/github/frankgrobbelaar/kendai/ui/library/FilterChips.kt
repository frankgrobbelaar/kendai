package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiSheet
import io.github.frankgrobbelaar.kendai.ui.kit.RadioRow
import io.github.frankgrobbelaar.kendai.ui.kit.SheetTitle
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners

/**
 * The search's filters, as on the design's search board: a chip for each, in ink with a tick once
 * it's set, or else outlined, saying any, which opens a sheet of its choices; and one for the
 * favourites, which a tap sets. A filter with only one choice in the library, such as the place
 * when every book is on the device, has no chip until it's set. The row scrolls, as the chips can
 * run past the screen's edge.
 */
@Composable
internal fun FilterRow(
    search: SearchShelf,
    places: List<Place>,
    onFilter: (SearchFilters) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by rememberSaveable { mutableStateOf<Filter?>(null) }
    val focus = LocalFocusManager.current
    val now = search.filters
    val shown =
        Filter.entries.filter {
            when (it) {
                Filter.Kind -> search.kinds.size > 1 || now.kind != null
                Filter.Status -> true
                Filter.Place -> places.size > 1 || now.place != null
                Filter.Format -> search.formats.size > 1 || now.format != null
            }
        }
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        shown.forEach { filter ->
            val value = valueOf(filter, now)
            val label = value ?: anyOf(filter)
            FilterChip(
                label = label,
                set = value != null,
                said = stringResource(R.string.filter_said, filterName(filter), label),
                onClick = {
                    // The field lets go first, so the sheet doesn't bring its keyboard back.
                    focus.clearFocus()
                    open = filter
                },
            )
        }
        FavouritesChip(now.favourites, onSet = { onFilter(now.copy(favourites = it)) })
    }
    open?.let { filter ->
        FilterSheet(
            title = filterName(filter),
            choices = choicesOf(filter, search, places),
            chosen = now,
            onChoose = {
                open = null
                onFilter(it)
            },
            onDismiss = { open = null },
        )
    }
}

/** The search's filters that each choose one of their kind, as their chips and sheets say. */
private enum class Filter {
    Kind,
    Status,
    Place,
    Format,
}

/** A filter's choice: what it's called, and the search's filters once it's chosen. */
private class FilterChoice(val label: String, val filters: SearchFilters)

/** What [filter] is called, as its sheet's title says it. */
@Composable
private fun filterName(filter: Filter): String =
    stringResource(
        when (filter) {
            Filter.Kind -> R.string.filter_kind
            Filter.Status -> R.string.filter_status
            Filter.Place -> R.string.filter_place
            Filter.Format -> R.string.filter_format
        }
    )

/** What [filter]'s chip says while it isn't set: "Any kind", or "Anywhere". */
@Composable
private fun anyOf(filter: Filter): String =
    stringResource(
        when (filter) {
            Filter.Kind -> R.string.filter_any_kind
            Filter.Status -> R.string.filter_any_status
            Filter.Place -> R.string.filter_anywhere
            Filter.Format -> R.string.filter_any_format
        }
    )

/** What [filter] is set to in [filters], as its chip says it, or null while it isn't set. */
@Composable
private fun valueOf(filter: Filter, filters: SearchFilters): String? =
    when (filter) {
        Filter.Kind -> filters.kind?.let { kindName(it) }
        Filter.Status -> filters.status?.let { statusName(it) }
        Filter.Place -> filters.place?.let { placeName(it) }
        Filter.Format -> filters.format?.label
    }

/**
 * What [filter]'s sheet offers: any, then what the library's books are, and what it's set to, which
 * they may no longer be.
 */
@Composable
private fun choicesOf(
    filter: Filter,
    search: SearchShelf,
    places: List<Place>,
): List<FilterChoice> {
    val now = search.filters
    val any = anyOf(filter)
    return when (filter) {
        Filter.Kind ->
            listOf(FilterChoice(any, now.copy(kind = null))) +
                (search.kinds + listOfNotNull(now.kind)).distinct().sorted().map {
                    FilterChoice(kindName(it), now.copy(kind = it))
                }
        Filter.Status ->
            listOf(FilterChoice(any, now.copy(status = null))) +
                StatusFilter.entries.map { FilterChoice(statusName(it), now.copy(status = it)) }
        Filter.Place ->
            listOf(FilterChoice(any, now.copy(place = null))) +
                (places + listOfNotNull(now.place)).distinct().map {
                    FilterChoice(placeName(it), now.copy(place = it))
                }
        Filter.Format ->
            listOf(FilterChoice(any, now.copy(format = null))) +
                (search.formats + listOfNotNull(now.format)).distinct().sorted().map {
                    FilterChoice(it.label, now.copy(format = it))
                }
    }
}

/** "Not finished", "New", "Reading" or "Finished". */
@Composable
private fun statusName(status: StatusFilter): String =
    stringResource(
        when (status) {
            StatusFilter.NotFinished -> R.string.filter_not_finished
            StatusFilter.New -> R.string.filter_new
            StatusFilter.Reading -> R.string.filter_reading
            StatusFilter.Finished -> R.string.filter_finished
        }
    )

/**
 * A filter's chip, as the design's search board draws it: in ink with a tick once it's [set], or
 * else outlined, opening its choices. TalkBack hears what it [said], "Kind: Books".
 */
@Composable
private fun FilterChip(
    label: String,
    set: Boolean,
    said: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ChipRow(
        label = label,
        set = set,
        icon = if (set) KendaiIcons.Check else KendaiIcons.Dropdown,
        modifier =
            modifier.clickable(role = Role.DropdownList, onClick = onClick).clearAndSetSemantics {
                contentDescription = said
            },
    )
}

/** Only the favourites, or every book: a tap sets it, or takes it away. */
@Composable
private fun FavouritesChip(set: Boolean, onSet: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    ChipRow(
        label = stringResource(R.string.filter_favourites),
        set = set,
        icon = if (set) KendaiIcons.Check else null,
        modifier = modifier.toggleable(value = set, role = Role.Checkbox, onValueChange = onSet),
    )
}

/**
 * A chip's look, as the Kit's chips: [set] in ink, or else outlined, its [label] then its [icon].
 * It looks small, but Android takes a tap within 48 dp of it as a tap on it.
 */
@Composable
private fun ChipRow(
    label: String,
    set: Boolean,
    icon: ImageVector?,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val ink = if (set) colors.surface else colors.onSurfaceVariant
    Row(
        modifier =
            Modifier.clip(WashiCorners.Chip)
                .background(if (set) colors.onSurface else colors.surface)
                .border(
                    Washi.ruleWidth,
                    if (set) colors.onSurface else colors.outlineVariant,
                    WashiCorners.Chip,
                )
                .then(modifier)
                .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
            color = ink,
        )
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(14.dp))
        }
    }
}

/** A filter's sheet: its [choices], the one [chosen] marked, each set at once ([onChoose]). */
@Composable
private fun FilterSheet(
    title: String,
    choices: List<FilterChoice>,
    chosen: SearchFilters,
    onChoose: (SearchFilters) -> Unit,
    onDismiss: () -> Unit,
) {
    KendaiSheet(onDismiss = onDismiss) {
        Column(
            Modifier.fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SheetTitle(title)
            Column(Modifier.selectableGroup()) {
                choices.forEach { choice ->
                    RadioRow(
                        label = choice.label,
                        selected = choice.filters == chosen,
                        onClick = { onChoose(choice.filters) },
                    )
                }
            }
        }
    }
}
