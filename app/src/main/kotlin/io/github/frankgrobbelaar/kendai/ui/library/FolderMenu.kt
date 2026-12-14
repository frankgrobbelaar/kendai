package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiSheet
import io.github.frankgrobbelaar.kendai.ui.kit.bookCountLabel

/**
 * What a long press on [folder] in the folder view offers, as the groups' menu does for a group:
 * hiding it from the library, with every book in it at any depth, which [onHide] does. Its files
 * stay where they are, and Settings › Library folders brings it back.
 */
@Composable
internal fun FolderMenu(
    folder: FolderItem,
    onHide: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    KendaiSheet(onDismiss = onDismiss, modifier = modifier) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 20.dp)) {
            MenuHeading(folder.name, bookCountLabel(folder.count))
            MenuRow(
                icon = KendaiIcons.Hide,
                label = stringResource(R.string.folder_hide),
                detail = stringResource(R.string.folder_hide_body),
                modifier = Modifier.clickable(role = Role.Button, onClick = onHide),
            )
        }
    }
}
