package io.github.frankgrobbelaar.kendai.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.files.isServerTop
import io.github.frankgrobbelaar.kendai.files.pathOfPicked
import io.github.frankgrobbelaar.kendai.ui.kit.BookRow
import io.github.frankgrobbelaar.kendai.ui.kit.FolderRow
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiDialog
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiSnackbar
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.Overline
import io.github.frankgrobbelaar.kendai.ui.kit.RuleButton
import io.github.frankgrobbelaar.kendai.ui.kit.bookCountLabel
import io.github.frankgrobbelaar.kendai.ui.kit.deviceWord
import io.github.frankgrobbelaar.kendai.ui.library.FolderItem
import io.github.frankgrobbelaar.kendai.ui.library.Place
import io.github.frankgrobbelaar.kendai.ui.library.placeName
import kotlinx.coroutines.delay

@Composable
fun LibraryFoldersRoute(
    onBack: () -> Unit,
    onAddOn: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LibraryFoldersViewModel = viewModel(factory = LibraryFoldersViewModel.Factory),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
            if (tree != null) viewModel.add(pathOfPicked(tree))
        }
    LibraryFoldersScreen(
        state = state,
        onBack = onBack,
        onAdd = { picker.launch(null) },
        onAddOn = onAddOn,
        onRemove = viewModel::remove,
        modifier = modifier,
        onUnhideFolder = viewModel::unhideFolder,
        onUnhide = viewModel::unhide,
        onPutBack = viewModel::putBack,
        removing = Removing(onUndo = viewModel::undo, onForget = viewModel::forgetRemoved),
    )
}

/**
 * What's done about a folder just taken out of the library: [onUndo] puts it back, and [onForget]
 * lets the one taken out by the id given go, once Undo isn't offered for it.
 */
class Removing(val onUndo: () -> Unit = {}, val onForget: (Int) -> Unit = {})

/**
 * Settings › Library folders, as on the design's settings board: the folders the library holds, by
 * place, each with Remove and the folders left out of it under it, each with Put back, then Add a
 * folder, which asks where when there are servers: on the device, with Android's picker, or on a
 * server, with kendai's chooser. Removing one never deletes a file, and the Kit's snackbar offers
 * to undo it a while ([removing]). The folders and books hidden from the library wait below, each
 * with Unhide.
 */
@Composable
fun LibraryFoldersScreen(
    state: LibraryFoldersUiState,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onAddOn: (String) -> Unit,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier,
    onUnhideFolder: (path: String) -> Unit = {},
    onUnhide: (fingerprint: String) -> Unit = {},
    onPutBack: (path: String) -> Unit = {},
    removing: Removing = Removing(),
) {
    var asking by rememberSaveable { mutableStateOf(false) }
    Box(modifier.fillMaxSize()) {
        Folders(
            state = state,
            onBack = onBack,
            onAdd = { if (state.servers.isEmpty()) onAdd() else asking = true },
            onRemove = onRemove,
            onPutBack = onPutBack,
            onUnhideFolder = onUnhideFolder,
            onUnhide = onUnhide,
        )
        state.removed?.let {
            RemovedSnackbar(it, removing, Modifier.align(Alignment.BottomCenter))
        }
    }
    if (asking) {
        WhereDialog(
            servers = state.servers,
            onPick = { serverId ->
                asking = false
                if (serverId == null) onAdd() else onAddOn(serverId)
            },
            onCancel = { asking = false },
        )
    }
}

/** The screen's bar, then its folders, the place to add one, and what's hidden. */
@Composable
private fun Folders(
    state: LibraryFoldersUiState,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onRemove: (String) -> Unit,
    onPutBack: (path: String) -> Unit,
    onUnhideFolder: (path: String) -> Unit,
    onUnhide: (fingerprint: String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val places = state.places
    Column(Modifier.fillMaxSize()) {
        KendaiTopBar(
            title = stringResource(R.string.folders_title),
            subtitle = stringResource(R.string.nav_settings),
            onBack = onBack,
        )
        Column(
            Modifier.weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 16.dp)
        ) {
            Text(
                text =
                    stringResource(
                        if (places?.isEmpty() == true) R.string.folders_none
                        else R.string.folders_note
                    ),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
            if (places != null) {
                Sections(places, onRemove, onPutBack)
                RuleButton(
                    text = stringResource(R.string.folders_add),
                    onClick = onAdd,
                    icon = KendaiIcons.Add,
                    modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                )
            }
            if (state.notOnDevice) {
                Text(
                    text = stringResource(R.string.choose_not_on_device, deviceWord()),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.primary,
                )
            }
            if (state.hiddenFolders.isNotEmpty() || state.hiddenBooks.isNotEmpty()) {
                Hidden(state, onUnhideFolder, onUnhide)
            }
        }
    }
}

/**
 * Says the folder [removed] is out of the library, with Undo, for a while, longer if the phone's
 * accessibility settings ask for more time to act; then it goes, as Undo does once it's used.
 */
@Composable
private fun RemovedSnackbar(
    removed: RemovedItem,
    removing: Removing,
    modifier: Modifier = Modifier,
) {
    val forget by rememberUpdatedState(removing.onForget)
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(removed) {
        delay(
            accessibility?.calculateRecommendedTimeoutMillis(
                UNDO_MILLIS,
                containsIcons = false,
                containsText = true,
                containsControls = true,
            ) ?: UNDO_MILLIS
        )
        forget(removed.id)
    }
    KendaiSnackbar(
        text = stringResource(R.string.folders_removed, removed.name),
        said = stringResource(R.string.folders_removed_described, removed.name),
        action = stringResource(R.string.folders_undo),
        onAction = removing.onUndo,
        modifier = modifier,
    )
}

private const val UNDO_MILLIS = 10_000L

/**
 * The library's folders, a section for each place they're on, each with Remove, each hidden one
 * saying so, as it shows no books, and the folders left out of each under it, with Put back.
 */
@Composable
private fun Sections(
    places: List<PlaceFolders>,
    onRemove: (String) -> Unit,
    onPutBack: (String) -> Unit,
) {
    val hiddenDetail = stringResource(R.string.folders_hidden)
    Column {
        places.forEachIndexed { index, (place, folders, hidden, leftOut) ->
            Overline(
                placeName(place),
                Modifier.padding(top = if (index == 0) 12.dp else 16.dp, bottom = 2.dp),
            )
            folders.forEach { folder ->
                FolderRow(
                    name = folder.name,
                    detail =
                        if (folder.path in hidden) hiddenDetail else bookCountLabel(folder.count),
                ) {
                    LinkButton(
                        text = stringResource(R.string.folders_remove),
                        onClick = { onRemove(folder.path) },
                        description = removeDescription(place, folder),
                    )
                }
                leftOut[folder.path].orEmpty().forEach { LeftOut(it, onPutBack) }
            }
        }
    }
}

/** A folder left out of the one above it, saying what it's left out of, with Put back. */
@Composable
private fun LeftOut(folder: LeftOutItem, onPutBack: (String) -> Unit) {
    FolderRow(
        name = folder.name,
        detail = stringResource(R.string.folders_left_out_in, folder.inside),
        modifier = Modifier.padding(start = 20.dp),
    ) {
        LinkButton(
            text = stringResource(R.string.folders_put_back),
            onClick = { onPutBack(folder.path) },
            description = stringResource(R.string.folders_put_back_described, folder.name),
        )
    }
}

/**
 * The folders hidden from the library, then the books, each with Unhide, under how many there are,
 * as on the design's board.
 */
@Composable
private fun Hidden(
    state: LibraryFoldersUiState,
    onUnhideFolder: (path: String) -> Unit,
    onUnhide: (fingerprint: String) -> Unit,
) {
    val unhide = stringResource(R.string.folders_unhide)
    Column(Modifier.padding(top = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
            Overline(
                stringResource(R.string.settings_hidden),
                Modifier.weight(1f).alignByBaseline(),
            )
            Text(
                text = hiddenLabel(HiddenCount(state.hiddenBooks.size, state.hiddenFolders.size)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.alignByBaseline(),
            )
        }
        state.hiddenFolders.forEach { folder ->
            FolderRow(
                name = folder.name,
                detail =
                    listOfNotNull(folder.where, bookCountLabel(folder.count)).joinToString(" · "),
            ) {
                LinkButton(
                    text = unhide,
                    onClick = { onUnhideFolder(folder.path) },
                    description = stringResource(R.string.folders_unhide_described, folder.name),
                )
            }
        }
        state.hiddenBooks.forEach { book ->
            BookRow(book) {
                LinkButton(
                    text = unhide,
                    onClick = { onUnhide(book.fingerprint) },
                    description = stringResource(R.string.folders_unhide_described, book.title),
                )
            }
        }
    }
}

/** Where the folder to add is: on the device, or on one of the [servers], picked by its id. */
@Composable
private fun WhereDialog(
    servers: List<Place.OnServer>,
    onPick: (serverId: String?) -> Unit,
    onCancel: () -> Unit,
) {
    KendaiDialog(
        title = stringResource(R.string.folders_add_where),
        onDismiss = onCancel,
        buttons = { LinkButton(text = stringResource(R.string.cancel), onClick = onCancel) },
    ) {
        Column {
            WhereRow(stringResource(R.string.folders_add_device), KendaiIcons.Folder) {
                onPick(null)
            }
            servers.forEach { server ->
                WhereRow(server.name, KendaiIcons.Nas) { onPick(server.serverId) }
            }
        }
    }
}

@Composable
private fun WhereRow(name: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(text = name, style = MaterialTheme.typography.bodyLarge)
    }
}

/**
 * What Remove says to TalkBack, as on the design's board: "Remove Books on this device", "Remove
 * Comics on NAS", or "Remove NAS" for a server's top folder, which is named after it.
 */
@Composable
private fun removeDescription(place: Place, folder: FolderItem): String =
    when {
        place !is Place.OnServer -> stringResource(R.string.folders_remove_on_device, folder.name)
        isServerTop(folder.path) -> stringResource(R.string.folders_remove_described, folder.name)
        else -> stringResource(R.string.folders_remove_on, folder.name, place.name)
    }
