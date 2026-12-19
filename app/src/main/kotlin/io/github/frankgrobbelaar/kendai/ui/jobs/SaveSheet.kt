package io.github.frankgrobbelaar.kendai.ui.jobs

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.files.deviceStorageRoot
import io.github.frankgrobbelaar.kendai.jobs.SaveFailure
import io.github.frankgrobbelaar.kendai.ui.kit.InkButton
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiSheet
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.RadioRow
import io.github.frankgrobbelaar.kendai.ui.kit.SheetTitle
import io.github.frankgrobbelaar.kendai.ui.kit.ruleUnder
import io.github.frankgrobbelaar.kendai.ui.library.sizeLabel
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners

/**
 * Saving what a job converted, as on the design's Saving board: as a new file, named and placed as
 * the user likes, or in place of the original. [onDiscard] throws the converted books away. It
 * scrolls, so all of it can be reached on a phone on its side or above the keyboard.
 */
@Composable
fun SaveSheet(
    state: SaveSheetState,
    onReplace: (Boolean) -> Unit,
    onRename: (String) -> Unit,
    onChangeFolder: () -> Unit,
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val one = state.books.size == 1
    KendaiSheet(onDismiss = onDismiss, modifier = modifier) {
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Heading(state)
            Column(Modifier.selectableGroup()) {
                NewFiles(state, one, onReplace, onRename, onChangeFolder)
                Replace(state.replace, one, onReplace)
            }
            Keeps(state.books.size, cleanedUp = state.job.cleanup != null)
            state.failure?.let {
                Text(
                    text = stringResource(it.words),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            InkButton(
                text = stringResource(R.string.save),
                onClick = onSave,
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth(),
            )
            LinkButton(
                text = stringResource(R.string.save_discard),
                onClick = onDiscard,
                enabled = !state.busy,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }
}

/**
 * What's being saved: "Save the converted book", then its title, format and size; or for Clean up,
 * "Save the cleaned-up file", then its title, pages, or its format if Clean up only wrote its
 * details, and size.
 */
@Composable
private fun Heading(state: SaveSheetState) {
    val books = state.books
    val cleanedUp = state.job.cleanup != null
    // None for an EPUB or an FB2, whose pages Clean up doesn't change: its format instead.
    val pages = state.job.cleanup?.made?.size?.takeIf { it > 0 }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        SheetTitle(
            stringResource(
                when {
                    cleanedUp -> R.string.save_title_cleaned
                    books.size == 1 -> R.string.save_title
                    else -> R.string.save_title_books
                }
            )
        )
        Text(
            text =
                stringResource(
                    R.string.save_book_line,
                    books.singleOrNull()?.title
                        ?: pluralStringResource(R.plurals.job_books, books.size, books.size),
                    if (pages != null) pluralStringResource(R.plurals.save_pages, pages, pages)
                    else JobWords.formatOf(state.job).orEmpty(),
                    sizeLabel(state.bytes),
                ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * The first choice: new files, with the one book's name and the folder they go in, above a
 * hairline.
 */
@Composable
private fun NewFiles(
    state: SaveSheetState,
    one: Boolean,
    onReplace: (Boolean) -> Unit,
    onRename: (String) -> Unit,
    onChangeFolder: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.ruleUnder().padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RadioRow(
            label = stringResource(if (one) R.string.save_new_file else R.string.save_new_files),
            selected = !state.replace,
            onClick = { onReplace(false) },
        )
        if (one) NameField(state.name, onRename)
        Row(
            modifier = Modifier.heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                KendaiIcons.Folder,
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = whereWords(state.folder, state.server),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            LinkButton(text = stringResource(R.string.save_change), onClick = onChangeFolder)
        }
    }
}

/**
 * The new file's name, kept here as it's typed, so typing never waits on the sheet's state, and
 * passed on with each change.
 */
@Composable
private fun NameField(name: String, onRename: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val typed = rememberTextFieldState(name)
    val rename by rememberUpdatedState(onRename)
    LaunchedEffect(typed) { snapshotFlow { typed.text.toString() }.collect { rename(it) } }
    val label = stringResource(R.string.save_name_field)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.save_name),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant,
        )
        BasicTextField(
            state = typed,
            lineLimits = TextFieldLineLimits.SingleLine,
            // A file's name, not words to correct.
            keyboardOptions =
                KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                ),
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            modifier =
                Modifier.fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .border(Washi.ruleWidth, colors.outlineVariant, WashiCorners.Button)
                    .semantics { contentDescription = label },
            decorator = { field ->
                Row(
                    Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    field()
                }
            },
        )
    }
}

/** The second choice: in place of the originals, which happens only once each new file is whole. */
@Composable
private fun Replace(chosen: Boolean, one: Boolean, onReplace: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .selectable(
                    selected = chosen,
                    role = Role.RadioButton,
                    onClick = { onReplace(true) },
                )
                .padding(top = 12.dp, bottom = 2.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text =
                    stringResource(if (one) R.string.save_replace else R.string.save_replace_books),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (chosen) FontWeight.Bold else null,
                color = if (chosen) colors.primary else colors.onSurface,
            )
            Text(
                text =
                    stringResource(
                        if (one) R.string.save_replace_body else R.string.save_replace_body_books
                    ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
        RadioButton(
            selected = chosen,
            onClick = null,
            colors =
                RadioButtonDefaults.colors(
                    selectedColor = colors.primary,
                    unselectedColor = colors.onSurfaceVariant,
                ),
        )
    }
}

/** What the new files keep of the originals, for [count] books, [cleanedUp] or converted. */
@Composable
private fun Keeps(count: Int, cleanedUp: Boolean) {
    val colors = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            KendaiIcons.Keep,
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text =
                if (cleanedUp) stringResource(R.string.save_keeps_cleaned)
                else pluralStringResource(R.plurals.save_keeps, count),
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
            color = colors.onSurfaceVariant,
        )
    }
}

/**
 * "In **Device › Download**", or "In **NAS › Books**" for a [folder] on the [server] of that name,
 * or next to the originals when there's no [folder].
 */
@Composable
private fun whereWords(folder: String?, server: String) =
    if (folder == null) {
        buildAnnotatedString { append(stringResource(R.string.save_next_to_originals)) }
    } else {
        val device = stringResource(R.string.library_device)
        val label =
            remember(folder, device, server) {
                labelOf(folder, deviceStorageRoot(), device, server)
            }
        val inWord = stringResource(R.string.save_in)
        buildAnnotatedString {
            append("$inWord ")
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(label) }
        }
    }

private val SaveFailure.words: Int
    get() =
        when (this) {
            SaveFailure.Gone -> R.string.save_failed_gone
            SaveFailure.NotAllowed -> R.string.save_failed_not_allowed
            SaveFailure.NoSpace -> R.string.save_failed_no_space
            SaveFailure.NameTaken -> R.string.save_failed_taken
            SaveFailure.BadName -> R.string.save_failed_bad_name
            SaveFailure.Changed -> R.string.save_failed_changed
            SaveFailure.OutOfReach -> R.string.save_failed_out_of_reach
        }
