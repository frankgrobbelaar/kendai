package io.github.frankgrobbelaar.kendai.ui.move

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ui.folders.FolderChoice
import io.github.frankgrobbelaar.kendai.ui.folders.Holding
import io.github.frankgrobbelaar.kendai.ui.folders.ListingFailure
import io.github.frankgrobbelaar.kendai.ui.kit.EmptyState
import io.github.frankgrobbelaar.kendai.ui.kit.FolderRow
import io.github.frankgrobbelaar.kendai.ui.kit.InkButton
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.RuleButton
import io.github.frankgrobbelaar.kendai.ui.kit.bookCountLabel
import io.github.frankgrobbelaar.kendai.ui.kit.ruleAbove
import io.github.frankgrobbelaar.kendai.ui.library.Place
import io.github.frankgrobbelaar.kendai.ui.library.Places
import io.github.frankgrobbelaar.kendai.ui.library.placeName
import io.github.frankgrobbelaar.kendai.ui.library.placesNamed
import io.github.frankgrobbelaar.kendai.ui.library.rememberAskToNotify
import io.github.frankgrobbelaar.kendai.ui.library.sizeLabel

@Composable
internal fun MoveBooksRoute(
    key: MoveBooks,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: MoveBooksViewModel = viewModel(factory = MoveBooksViewModel.factory(key)),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val closing by rememberUpdatedState(onClose)
    LaunchedEffect(state.started) { if (state.started) closing() }
    // Back goes up a folder, and from a place's top, out.
    BackHandler { if (!viewModel.up()) onClose() }
    val notifying = rememberAskToNotify()
    MoveBooksScreen(
        state = state,
        actions =
            MoveActions(
                onPlace = viewModel::showPlace,
                onOpen = viewModel::open,
                onRetry = viewModel::retry,
                onStart = { copies, named ->
                    notifying()
                    viewModel.start(copies, named)
                },
                onClose = onClose,
            ),
        modifier = modifier,
    )
}

/**
 * What can be done choosing where books go: open a place ([onPlace]) or a folder ([onOpen]), list
 * one again ([onRetry]), move or copy the books there ([onStart]), the folder named as the screen
 * names it, or leave ([onClose]).
 */
class MoveActions(
    val onPlace: (Place) -> Unit = {},
    val onOpen: (String) -> Unit = {},
    val onRetry: () -> Unit = {},
    val onStart: (copies: Boolean, named: String) -> Unit = { _, _ -> },
    val onClose: () -> Unit = {},
)

/**
 * Move or copy, as on the design's board: a tab for the device and each server, the way down to the
 * folder open, the folders in it, each with the books it holds, and at the foot, what goes where,
 * with Copy here and Move here.
 */
@Composable
fun MoveBooksScreen(state: MoveBooksUiState, actions: MoveActions, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize()) {
        KendaiTopBar(
            title = pluralStringResource(R.plurals.move_title, state.count ?: 0, state.count ?: 0),
            subtitle = stringResource(R.string.move_subtitle),
            onBack = actions.onClose,
            backIcon = KendaiIcons.Close,
            backDescription = stringResource(R.string.clean_up_close),
        )
        Places(state.places, state.place, unreachable = emptySet(), onPlace = actions.onPlace)
        Crumbs(state.crumbs, placeName(state.place), actions.onOpen)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val folders = state.folders
            when {
                state.failure != null -> Failure(state.failure, state.place, actions.onRetry)
                folders == null -> Note(stringResource(R.string.choose_server_listing))
                folders.isEmpty() -> Note(stringResource(R.string.move_no_folders))
                else ->
                    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
                        items(folders, key = { it.location }) { folder ->
                            Folder(folder, onOpen = { actions.onOpen(folder.location) })
                        }
                    }
            }
        }
        Foot(state, actions)
    }
}

/**
 * "Device › Books › Classics", the [crumbs] from the [place] down, each step but the last a way
 * back up, as big as a finger.
 */
@Composable
internal fun Crumbs(
    crumbs: List<Crumb>,
    place: String,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodySmall
    Row(
        modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState(), reverseScrolling = true)
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        crumbs.forEachIndexed { index, crumb ->
            val last = index == crumbs.lastIndex
            if (index > 0) Text(text = "›", style = style, color = colors.onSurfaceVariant)
            Text(
                text = crumb.name.ifEmpty { place },
                style = style,
                color = if (last) colors.onSurface else colors.onSurfaceVariant,
                fontWeight = if (last) FontWeight.Bold else null,
                modifier =
                    if (last) Modifier
                    else
                        Modifier.clickable(role = Role.Button) { onOpen(crumb.location) }
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .wrapContentSize(),
            )
        }
    }
}

/** A folder to go into, with the books it holds as they're counted. */
@Composable
private fun Folder(folder: FolderChoice, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val holding = folder.holding
    FolderRow(
        name = folder.name,
        detail =
            when (holding) {
                Holding.Counting -> stringResource(R.string.choose_counting)
                Holding.Unknown -> stringResource(R.string.choose_unknown)
                is Holding.Books -> bookCountLabel(holding.count)
            },
        modifier =
            modifier.clickable(
                onClickLabel = stringResource(R.string.choose_open, folder.name),
                role = Role.Button,
                onClick = onOpen,
            ),
    ) {
        Icon(
            KendaiIcons.Chevron,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** What goes where, then Copy here and Move here, while there's something to do; see [footLine]. */
@Composable
private fun Foot(state: MoveBooksUiState, actions: MoveActions, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val place = placeName(state.place)
    val into = state.crumbs.joinToString(" › ") { it.name.ifEmpty { place } }
    val named = state.crumbs.lastOrNull()?.name?.ifEmpty { place }.orEmpty()
    Column(
        modifier
            .fillMaxWidth()
            .ruleAbove()
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        footLine(state, into)?.let { line ->
            Text(
                text =
                    buildAnnotatedString {
                        append(line)
                        val at = line.lastIndexOf(into)
                        val bold = SpanStyle(color = colors.onSurface, fontWeight = FontWeight.Bold)
                        if (into.isNotEmpty() && at >= 0) addStyle(bold, at, at + into.length)
                    },
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RuleButton(
                text = stringResource(R.string.move_copy_here),
                onClick = { actions.onStart(true, named) },
                enabled = state.canStart,
                modifier = Modifier.weight(1f),
            )
            InkButton(
                text = stringResource(R.string.move_here),
                onClick = { actions.onStart(false, named) },
                enabled = state.canStart,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * What goes [into] the folder open, and where it comes from ([goingLine]); or, with every book
 * there already, only that; or, with none of the books left in the library, that. Nothing while the
 * books are read, or no folder's open.
 */
@Composable
private fun footLine(state: MoveBooksUiState, into: String): String? =
    when {
        state.count == null -> null
        state.count == 0 -> stringResource(R.string.move_none_left)
        into.isEmpty() -> null
        state.here ->
            stringResource(
                R.string.move_into,
                pluralStringResource(R.plurals.move_books, state.count, state.count),
                into,
            ) + pluralStringResource(R.plurals.move_here_already, state.count)
        else -> goingLine(state, state.count, into)
    }

/**
 * What goes [into] the folder open of the [count] books, and where it comes from, as Delete names
 * places: "3 books, 8.4 MB, from NAS (Books › Holmes) and this device (Download), into Device ›
 * Books". Then the books with a copy there already, which stay as they are, and those going whose
 * other copies stay where they are, and a folder the library doesn't look in, as the books would
 * leave it.
 */
@Composable
private fun goingLine(state: MoveBooksUiState, count: Int, into: String): String {
    val going = state.from.size
    val books = pluralStringResource(R.plurals.move_books, going, going)
    val from = placesNamed(state.from, state.places, counted = false)
    val there = count - going
    val stay = state.others
    return stringResource(R.string.move_what, books, sizeLabel(state.size), from, into) +
        (if (there > 0) pluralStringResource(R.plurals.move_there_already, there, there) else "") +
        (if (stay > 0) pluralStringResource(R.plurals.move_others_stay, stay, stay) else "") +
        (if (state.inLibrary) "" else stringResource(R.string.move_outside))
}

/** A line on its own where the folders would be. */
@Composable
internal fun Note(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(horizontal = 20.dp, vertical = 14.dp),
    )
}

/** Why the folder open couldn't be listed, with Try again unless its server's gone. */
@Composable
internal fun Failure(failure: ListingFailure, place: Place, onRetry: () -> Unit) {
    val name = placeName(place)
    val body =
        when (failure) {
            ListingFailure.NoAnswer -> stringResource(R.string.choose_server_failed_body, name)
            ListingFailure.Missing -> stringResource(R.string.choose_server_missing_body, name)
            is ListingFailure.ShareGone ->
                stringResource(R.string.choose_server_share_gone_body, name, failure.share)
            ListingFailure.Locked -> stringResource(R.string.choose_server_locked_body, name)
            ListingFailure.SetUp -> stringResource(R.string.choose_server_set_up_body, name)
            ListingFailure.Gone -> stringResource(R.string.choose_server_gone_body)
        }
    EmptyState(
        icon = if (place == Place.Device) KendaiIcons.Folder else KendaiIcons.Nas,
        title = stringResource(R.string.choose_server_failed_title),
        body = body,
        action =
            if (failure == ListingFailure.Gone) {
                null
            } else {
                {
                    LinkButton(
                        text = stringResource(R.string.choose_server_retry),
                        onClick = onRetry,
                    )
                }
            },
    )
}
