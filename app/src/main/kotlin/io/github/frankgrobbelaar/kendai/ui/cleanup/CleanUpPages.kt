package io.github.frankgrobbelaar.kendai.ui.cleanup

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.cleanup.NewCover
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.kit.SelectionMark
import io.github.frankgrobbelaar.kendai.ui.kit.ruleAbove
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners

/**
 * The book's pages, to turn, move or remove: tapping pages chooses them, and the bar under them
 * acts on those chosen. A page removed, or left out as blank, stays in its place, dimmed, so it can
 * be put back.
 */
@Composable
internal fun PagesStep(
    state: CleanUpUiState,
    actions: CleanUpActions,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        KendaiTopBar(
            title = stringResource(R.string.clean_up_pages_title),
            subtitle =
                pluralStringResource(
                    R.plurals.clean_up_pages_kept,
                    state.count,
                    state.kept,
                    state.count,
                ),
            onBack = actions.back,
        )
        val hint =
            when {
                !state.fixes.dropBlank -> stringResource(R.string.clean_up_pages_hint)
                state.looking -> stringResource(R.string.clean_up_looking_for_blank)
                else -> stringResource(R.string.clean_up_blank_hint)
            }
        Text(
            text = hint,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = TILE),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(state.pages, key = { it.page }) { choice ->
                PageTile(
                    choice = choice,
                    leftOut =
                        when {
                            choice.removed -> LeftOut.Removed
                            state.blank(choice) -> LeftOut.Blank
                            state.halfBlank(choice) -> LeftOut.HalfBlank
                            else -> null
                        },
                    chosen = choice.page in state.chosen,
                    thumbnail = actions.thumbnail,
                    onToggle = { actions.toggle(choice.page) },
                )
            }
        }
        if (state.chosen.isNotEmpty()) PageTools(state.chosenLeftOut, actions)
    }
}

/**
 * A comic's pages, those kept, to choose its cover from: the one chosen is marked, and choosing one
 * goes back to the fixes. The pages stay in their order.
 */
@Composable
internal fun CoverStep(
    state: CleanUpUiState,
    actions: CleanUpActions,
    modifier: Modifier = Modifier,
) {
    val kept = remember(state.pages) { state.pages.filterNot { it.removed } }
    val cover = (state.details?.cover as? NewCover.Page)?.index
    Column(modifier.fillMaxSize()) {
        KendaiTopBar(title = stringResource(R.string.clean_up_cover_title), onBack = actions.back)
        Text(
            text = stringResource(R.string.clean_up_cover_hint),
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = TILE),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(kept, key = { it.page }) { choice ->
                PageTile(
                    choice = choice,
                    leftOut = null,
                    chosen = choice.page == cover,
                    thumbnail = actions.thumbnail,
                    onToggle = { actions.chooseCover(choice.page) },
                    role = Role.RadioButton,
                )
            }
        }
    }
}

/** What TalkBack hears of a page turned one, two and three quarter turns clockwise. */
private val TURNED =
    listOf(
        R.string.clean_up_turned_right,
        R.string.clean_up_turned_over,
        R.string.clean_up_turned_left,
    )

/** How a page is left out, wholly or a half of it: as it's removed, or blank. */
private enum class LeftOut(val tag: Int, val description: Int, val dimmed: Boolean) {
    Removed(R.string.clean_up_removed, R.string.clean_up_page_removed, dimmed = true),
    Blank(R.string.clean_up_blank_tag, R.string.clean_up_page_blank, dimmed = true),
    HalfBlank(R.string.clean_up_half_blank, R.string.clean_up_page_half_blank, dimmed = false),
}

/**
 * One page: its picture, turned as chosen, its number, whether it's chosen, and whether it's
 * [leftOut], or half of it. It's one of many chosen together, or, as a [role] says, the one.
 */
@Composable
private fun PageTile(
    choice: PageChoice,
    leftOut: LeftOut?,
    chosen: Boolean,
    thumbnail: suspend (Int) -> ImageBitmap?,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    role: Role = Role.Checkbox,
) {
    val colors = MaterialTheme.colorScheme
    val picture by
        produceState<ImageBitmap?>(null, choice.page, thumbnail) { value = thumbnail(choice.page) }
    val page = stringResource(leftOut?.description ?: R.string.clean_up_page, choice.page + 1)
    // TalkBack is told it's turned, as the picture shows.
    val turned = TURNED.getOrNull(choice.turns - 1)?.let { stringResource(it) }
    val label = if (turned == null) page else stringResource(R.string.clean_up_and, page, turned)
    Column(
        modifier =
            modifier
                .toggleable(value = chosen, role = role, onValueChange = { onToggle() })
                .semantics(mergeDescendants = true) { contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier =
                Modifier.fillMaxWidth()
                    .aspectRatio(1f)
                    .border(
                        width = if (chosen) 2.dp else 1.dp,
                        color = if (chosen) colors.primary else colors.outlineVariant,
                        shape = WashiCorners.Tile,
                    )
                    .padding(8.dp),
            contentAlignment = Alignment.Center,
        ) {
            picture?.let {
                Image(
                    bitmap = it,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier =
                        Modifier.fillMaxSize()
                            .rotate(QUARTER_DEGREES * choice.turns)
                            .alpha(if (leftOut?.dimmed == true) REMOVED_ALPHA else 1f),
                )
            }
            if (leftOut != null) {
                Text(
                    text = stringResource(leftOut.tag),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurface,
                    modifier =
                        Modifier.background(colors.surface, WashiCorners.Button)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            if (chosen) SelectionMark(selected = true, modifier = Modifier.align(Alignment.TopEnd))
        }
        Text(
            text = (choice.page + 1).toString(),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant,
        )
    }
}

/**
 * What can be done with the pages chosen: turn them, move them, and remove them, or put them back
 * if they're all [leftOut], or partly.
 */
@Composable
private fun PageTools(leftOut: Boolean, actions: CleanUpActions, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().ruleAbove().padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        Tool(
            icon = KendaiIcons.TurnLeft,
            label = stringResource(R.string.clean_up_turn_left),
            onClick = { actions.turn(-1) },
        )
        Tool(
            icon = KendaiIcons.TurnRight,
            label = stringResource(R.string.clean_up_turn_right),
            onClick = { actions.turn(1) },
        )
        Tool(
            icon = KendaiIcons.ChevronBack,
            label = stringResource(R.string.clean_up_earlier),
            onClick = { actions.move(-1) },
        )
        Tool(
            icon = KendaiIcons.Chevron,
            label = stringResource(R.string.clean_up_later),
            onClick = { actions.move(1) },
        )
        if (leftOut) {
            Tool(KendaiIcons.Add, stringResource(R.string.clean_up_put_back), actions.putBack)
        } else {
            Tool(KendaiIcons.Close, stringResource(R.string.clean_up_remove), actions.remove)
        }
    }
}

/** A tool on the pages' bar: its icon over its name. */
@Composable
private fun Tool(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .widthIn(min = 64.dp)
                .heightIn(min = 56.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
        Text(text = label, style = MaterialTheme.typography.labelSmall)
    }
}

/** The narrowest a page's tile is. */
private val TILE = 96.dp
private const val QUARTER_DEGREES = 90f
private const val REMOVED_ALPHA = 0.35f
