package io.github.frankgrobbelaar.kendai.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.files.isServerTop
import io.github.frankgrobbelaar.kendai.files.pathOfPicked
import io.github.frankgrobbelaar.kendai.ui.kit.FolderRow
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.Overline
import io.github.frankgrobbelaar.kendai.ui.kit.bookCountLabel
import io.github.frankgrobbelaar.kendai.ui.library.FolderItem
import io.github.frankgrobbelaar.kendai.ui.library.Place
import io.github.frankgrobbelaar.kendai.ui.library.placeName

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
    )
}

/**
 * Settings › Library folders, as on the design's settings board: the folders the library holds, a
 * section for the device and one for each server, each with Remove. Each section ends with Add a
 * folder: the device's with Android's picker, a server's with kendai's chooser. Removing one never
 * deletes a file.
 */
@Composable
fun LibraryFoldersScreen(
    state: LibraryFoldersUiState,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onAddOn: (String) -> Unit,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val places = state.places
    Column(modifier.fillMaxSize()) {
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
                        if (places?.all { it.folders.isEmpty() } == true) R.string.folders_none
                        else R.string.folders_note
                    ),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
            places?.forEachIndexed { index, (place, folders) ->
                Overline(
                    placeName(place),
                    Modifier.padding(top = if (index == 0) 12.dp else 16.dp, bottom = 2.dp),
                )
                folders.forEach { folder ->
                    FolderRow(name = folder.name, detail = bookCountLabel(folder.count)) {
                        LinkButton(
                            text = stringResource(R.string.folders_remove),
                            onClick = { onRemove(folder.path) },
                            description = removeDescription(place, folder),
                        )
                    }
                }
                LinkButton(
                    text = stringResource(R.string.folders_add),
                    onClick = if (place is Place.OnServer) ({ onAddOn(place.serverId) }) else onAdd,
                    icon = KendaiIcons.Add,
                    description =
                        if (place is Place.OnServer) {
                            stringResource(R.string.folders_add_on, place.name)
                        } else {
                            stringResource(R.string.folders_add_on_device)
                        },
                    modifier = Modifier.padding(top = 8.dp),
                )
                if (place == Place.Device && state.notOnDevice) {
                    Text(
                        text = stringResource(R.string.choose_not_on_device),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.primary,
                    )
                }
            }
        }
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
