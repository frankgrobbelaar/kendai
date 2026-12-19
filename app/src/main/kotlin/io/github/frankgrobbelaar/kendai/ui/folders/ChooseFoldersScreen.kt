package io.github.frankgrobbelaar.kendai.ui.folders

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ui.kit.EmptyState
import io.github.frankgrobbelaar.kendai.ui.kit.FolderRow
import io.github.frankgrobbelaar.kendai.ui.kit.InkButton
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.TickBox
import io.github.frankgrobbelaar.kendai.ui.kit.bookCountLabel

@Composable
fun ChooseFoldersRoute(
    serverId: String,
    onFinish: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ChooseFoldersViewModel =
        viewModel(key = serverId, factory = ChooseFoldersViewModel.factory(serverId)),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val finish by rememberUpdatedState(onFinish)
    LaunchedEffect(state.saved) { if (state.saved) finish() }
    val back = { if (!viewModel.up()) onBack() }
    BackHandler(onBack = back)
    ChooseFoldersScreen(
        state = state,
        actions =
            ChooseFoldersActions(
                onOpen = viewModel::open,
                onToggle = viewModel::toggle,
                onSave = viewModel::save,
                onRetry = viewModel::retry,
                onBack = back,
            ),
        modifier = modifier,
    )
}

/** What can be done while choosing folders. */
class ChooseFoldersActions(
    val onOpen: (String) -> Unit,
    val onToggle: (String) -> Unit,
    val onSave: () -> Unit,
    val onRetry: () -> Unit,
    val onBack: () -> Unit,
)

/**
 * Choosing a server's folders, as on the design's board: where you are, the folders there with the
 * books each holds, ticked to join the library or unticked to leave them out of a folder that does,
 * and the books in the folder itself, if any. The button adds the folders chosen, or saves the
 * changes once any are left out or put back.
 */
@Composable
fun ChooseFoldersScreen(
    state: ChooseFoldersUiState,
    actions: ChooseFoldersActions,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        KendaiTopBar(
            // A server that's gone has no name to put in the title.
            title =
                if (state.server.isEmpty()) stringResource(R.string.choose_title)
                else stringResource(R.string.choose_server_title, state.server),
            onBack = actions.onBack,
        )
        Column(
            Modifier.weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 4.dp)
        ) {
            Where(state)
            Text(
                text = stringResource(R.string.choose_server_intro),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(top = 10.dp, bottom = 6.dp),
            )
            when {
                state.failure != null -> Failure(state.failure, state.server, actions.onRetry)
                state.folders == null ->
                    Text(
                        text = stringResource(R.string.choose_server_listing),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                else -> Choices(state, actions)
            }
            Text(
                text = stringResource(R.string.choose_server_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 14.dp, bottom = 8.dp),
            )
        }
        val count = state.chosen.size
        InkButton(
            text =
                if (
                    state.leavingOut.isEmpty() &&
                        state.puttingBack.isEmpty() &&
                        state.takingOut.isEmpty()
                ) {
                    pluralStringResource(R.plurals.choose_add, count, count)
                } else {
                    stringResource(R.string.choose_save)
                },
            onClick = actions.onSave,
            enabled = state.changed,
            modifier =
                Modifier.fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
        )
    }
}

/** Why the folder open couldn't be listed, with Try again unless the server's gone. */
@Composable
private fun Failure(failure: ListingFailure, server: String, onRetry: () -> Unit) {
    val body =
        when (failure) {
            ListingFailure.NoAnswer -> stringResource(R.string.choose_server_failed_body, server)
            ListingFailure.Missing -> stringResource(R.string.choose_server_missing_body, server)
            is ListingFailure.ShareGone ->
                stringResource(R.string.choose_server_share_gone_body, server, failure.share)
            ListingFailure.Locked -> stringResource(R.string.choose_server_locked_body, server)
            ListingFailure.SetUp -> stringResource(R.string.choose_server_set_up_body, server)
            ListingFailure.Gone -> stringResource(R.string.choose_server_gone_body)
        }
    EmptyState(
        icon = KendaiIcons.Nas,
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

/** Where you are on the server, the folder open in bold, and how many folders it holds. */
@Composable
private fun Where(state: ChooseFoldersUiState, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text =
                buildAnnotatedString {
                    state.crumbs.dropLast(1).forEach { append("$it › ") }
                    withStyle(SpanStyle(color = colors.onSurface, fontWeight = FontWeight.Bold)) {
                        append(state.crumbs.lastOrNull().orEmpty())
                    }
                },
            fontSize = 13.sp,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        val folders = state.folders
        if (folders != null) {
            Text(
                text = pluralStringResource(R.plurals.folder_count, folders.size, folders.size),
                fontSize = 13.sp,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

/** The folder open, if it holds books itself, then the folders in it. */
@Composable
private fun Choices(
    state: ChooseFoldersUiState,
    actions: ChooseFoldersActions,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        state.here?.let { here ->
            val name = stringResource(R.string.choose_books_in, here.name)
            Choice(name, here, state, actions, opens = false)
        }
        state.folders.orEmpty().forEach { folder ->
            val opens = folder.holdsBooks || state.decidedInside(folder.location)
            Choice(folder.name, folder, state, actions, opens = opens)
        }
    }
}

/**
 * A folder that can be chosen with its tick and, if it [opens], opened with a tap. One without
 * books has neither, unless a folder inside it is chosen or left out, to change. A folder in one
 * that's chosen is chosen with it, and unticked, left out of it. One of the library's own has its
 * tick even before its books are counted, and unticked, it's taken out of the library.
 */
@Composable
private fun Choice(
    name: String,
    choice: FolderChoice,
    state: ChooseFoldersUiState,
    actions: ChooseFoldersActions,
    opens: Boolean,
    modifier: Modifier = Modifier,
) {
    val holding = choice.holding
    val detail =
        when (holding) {
            Holding.Counting -> stringResource(R.string.choose_counting)
            Holding.Unknown -> stringResource(R.string.choose_unknown)
            is Holding.Books -> bookCountLabel(holding.count)
        }
    val open = stringResource(R.string.choose_open, name)
    val ticked = state.ticked(choice.location)
    FolderRow(
        name = name,
        detail = detail,
        modifier =
            if (opens) {
                modifier.clickable(onClickLabel = open, role = Role.Button) {
                    actions.onOpen(choice.location)
                }
            } else {
                modifier
            },
    ) {
        val decided = state.decidedInside(choice.location)
        val books = holding is Holding.Books && holding.count.books > 0
        if (books || decided || choice.location in state.held) {
            val choose = stringResource(R.string.choose_tick, name)
            // TalkBack says why a tick is as it is, where the tick alone doesn't.
            val why = state.whyOf(choice.location)?.let { said(it) }
            Box(
                Modifier.minimumInteractiveComponentSize()
                    .toggleable(
                        value = ticked,
                        role = Role.Checkbox,
                        onValueChange = { actions.onToggle(choice.location) },
                    )
                    .semantics {
                        contentDescription = choose
                        if (why != null) stateDescription = why
                    },
                contentAlignment = Alignment.Center,
            ) {
                TickBox(ticked)
            }
        }
        if (opens) {
            Icon(
                KendaiIcons.Chevron,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** What TalkBack says of a tick as it is, for [why]. */
@Composable
private fun said(why: TickWhy): String =
    stringResource(
        when (why) {
            TickWhy.InLibrary -> R.string.choose_in_library
            TickWhy.InLibraryWithFolder -> R.string.choose_in_library_with_folder
            TickWhy.WithFolder -> R.string.choose_with_folder
            TickWhy.LeftOut -> R.string.choose_left_out
            TickWhy.LeftOutWithFolder -> R.string.choose_left_out_with_folder
        }
    )
