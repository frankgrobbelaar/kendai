package io.github.frankgrobbelaar.kendai.ui.sync

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ui.kit.FolderRow
import io.github.frankgrobbelaar.kendai.ui.kit.InkButton
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.kit.ruleAbove
import io.github.frankgrobbelaar.kendai.ui.library.Place
import io.github.frankgrobbelaar.kendai.ui.move.Crumb
import io.github.frankgrobbelaar.kendai.ui.move.Crumbs
import io.github.frankgrobbelaar.kendai.ui.move.Failure
import io.github.frankgrobbelaar.kendai.ui.move.Note

@Composable
internal fun SyncFolderRoute(
    key: ChooseSyncFolder,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SyncFolderViewModel = viewModel(factory = SyncFolderViewModel.factory(key)),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val closing by rememberUpdatedState(onClose)
    LaunchedEffect(state.chosen) { if (state.chosen) closing() }
    // Back goes up a folder, and from the server's top, out.
    BackHandler { if (!viewModel.up()) onClose() }
    SyncFolderScreen(
        state = state,
        actions =
            SyncFolderActions(
                onOpen = viewModel::open,
                onRetry = viewModel::retry,
                onChoose = viewModel::choose,
                onClose = onClose,
            ),
        serverId = key.serverId,
        modifier = modifier,
    )
}

/**
 * What can be done choosing the sync folder: open a folder ([onOpen]), list one again ([onRetry]),
 * sync through the one open ([onChoose]), or leave ([onClose]).
 */
@Immutable
class SyncFolderActions(
    val onOpen: (String) -> Unit = {},
    val onRetry: () -> Unit = {},
    val onChoose: () -> Unit = {},
    val onClose: () -> Unit = {},
)

/**
 * Choosing the folder sync goes through on the server with [serverId], as Move or copy chooses one:
 * the way down to the folder open, the folders in it, and at the foot, where kendai will keep its
 * notes, with Sync here.
 */
@Composable
fun SyncFolderScreen(
    state: SyncFolderUiState,
    actions: SyncFolderActions,
    serverId: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        KendaiTopBar(
            title = stringResource(R.string.sync_folder_title),
            onBack = actions.onClose,
            backIcon = KendaiIcons.Close,
            backDescription = stringResource(R.string.clean_up_close),
        )
        Crumbs(state.crumbs, state.server, actions.onOpen)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val folders = state.folders
            when {
                state.failure != null ->
                    Failure(state.failure, Place.OnServer(serverId, state.server), actions.onRetry)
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
        Foot(state, actions.onChoose)
    }
}

/** A folder to go into. */
@Composable
private fun Folder(folder: Crumb, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    FolderRow(
        name = folder.name,
        detail = null,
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

/**
 * Where kendai will keep its notes, "in a kendai folder in NAS › Books", or that it syncs there
 * already from another device, then Sync here.
 */
@Composable
private fun Foot(state: SyncFolderUiState, onChoose: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val where = state.crumbs.joinToString(" › ") { it.name.ifEmpty { state.server } }
    Column(
        modifier
            .fillMaxWidth()
            .ruleAbove()
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val what =
            stringResource(
                if (state.used) R.string.sync_folder_used else R.string.sync_folder_what,
                where,
            )
        Text(
            text =
                buildAnnotatedString {
                    append(what)
                    val at = what.indexOf(where)
                    val bold = SpanStyle(color = colors.onSurface, fontWeight = FontWeight.Bold)
                    if (where.isNotEmpty() && at >= 0) addStyle(bold, at, at + where.length)
                },
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        InkButton(
            text = stringResource(R.string.sync_here),
            onClick = onChoose,
            enabled = state.canChoose,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
