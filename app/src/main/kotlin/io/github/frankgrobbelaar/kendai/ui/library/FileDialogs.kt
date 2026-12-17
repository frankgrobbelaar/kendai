package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.files.badCharactersIn
import io.github.frankgrobbelaar.kendai.files.baseOf
import io.github.frankgrobbelaar.kendai.files.cleanName
import io.github.frankgrobbelaar.kendai.files.deviceStorageRoot
import io.github.frankgrobbelaar.kendai.files.extensionOf
import io.github.frankgrobbelaar.kendai.files.fittedName
import io.github.frankgrobbelaar.kendai.files.nameOf
import io.github.frankgrobbelaar.kendai.files.parentOf
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import io.github.frankgrobbelaar.kendai.files.serverPathOf
import io.github.frankgrobbelaar.kendai.ui.details.foldersOf
import io.github.frankgrobbelaar.kendai.ui.kit.InkButton
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiDialog
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiField
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.SealButton
import io.github.frankgrobbelaar.kendai.ui.kit.ruleAbove
import io.github.frankgrobbelaar.kendai.ui.kit.ruleUnder

/** The question asked once before the chosen books' files change. */
enum class FileQuestion {
    Delete,
    Rename,
}

/**
 * What changes the chosen books' files: [onKeepOffline] keeps those on servers offline, and
 * [onFreeOffline] frees their room again; once asked, [onDelete] deletes them, and [onRename] gives
 * each the name it's given, by its path.
 */
class FileChanges(
    val onKeepOffline: () -> Unit = {},
    val onFreeOffline: () -> Unit = {},
    val onDelete: () -> Unit = {},
    val onRename: (names: Map<String, String>) -> Unit = {},
)

/**
 * The [question] asked once before the files of the books chosen in [state] change, which closes
 * ([onClose]) as it's answered, and [changes] them if the answer's yes.
 */
@Composable
internal fun FileQuestions(
    question: FileQuestion,
    state: LibraryUiState,
    changes: FileChanges,
    onClose: () -> Unit,
) {
    when (question) {
        FileQuestion.Delete ->
            DeleteBooksDialog(
                books = state.chosen,
                places = state.places,
                onDelete = {
                    onClose()
                    changes.onDelete()
                },
                onCancel = onClose,
            )
        FileQuestion.Rename ->
            RenameBooksDialog(
                books = state.chosen,
                places = state.places,
                onRename = {
                    onClose()
                    changes.onRename(it)
                },
                onCancel = onClose,
            )
    }
}

/**
 * Asked once before [books] are deleted for good, as on the design's board: what, how much, and
 * where, each book named with its place, among [places].
 */
@Composable
internal fun DeleteBooksDialog(
    books: List<BookItem>,
    places: List<Place>,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    KendaiDialog(
        title =
            books.singleOrNull()?.let { stringResource(R.string.delete_one_title, it.title) }
                ?: pluralStringResource(R.plurals.delete_title, books.size, books.size),
        onDismiss = onCancel,
        buttons = {
            LinkButton(text = stringResource(R.string.cancel), onClick = onCancel)
            SealButton(text = stringResource(R.string.action_delete), onClick = onDelete)
        },
        // Up to 500 books: the list scrolls, and Delete and Cancel stay in sight.
        scrolls = true,
    ) {
        Text(
            text = stringResource(R.string.delete_body, sizeAndPlaces(books, places)),
            style = MaterialTheme.typography.bodyMedium,
        )
        val names = remember(places) { serverNames(places) }
        LazyColumn(Modifier.weight(1f, fill = false).ruleAbove()) {
            items(books, key = { it.path }) { book ->
                AskedRow(
                    name = book.title,
                    note =
                        serverIdOf(book.path)?.let { names[it].orEmpty() }
                            ?: stringResource(R.string.folders_add_device),
                )
            }
        }
    }
}

/**
 * Asked once before [books]' files are renamed: for one book, the name to give it, its extension
 * kept; for several, names made from their details, as "Author – Title", each shown.
 */
@Composable
internal fun RenameBooksDialog(
    books: List<BookItem>,
    places: List<Place>,
    onRename: (names: Map<String, String>) -> Unit,
    onCancel: () -> Unit,
) {
    val one = books.singleOrNull()
    if (one != null) RenameOne(one, places, onRename, onCancel)
    else RenameMany(books, places, onRename, onCancel)
}

/** How several books' files are named from their details. */
enum class Naming {
    AuthorTitle,
    Title,
}

/** The name [book]'s file takes from its details, as [naming] says, keeping its extension. */
internal fun nameFromDetails(book: BookItem, naming: Naming): String {
    val old = nameOf(book.path)
    val details =
        if (naming == Naming.Title || book.author.isBlank()) book.title
        else "${book.author} – ${book.title}"
    return fittedName(cleanName(details).ifEmpty { baseOf(old) }, extensionOf(old))
}

@Composable
private fun RenameOne(
    book: BookItem,
    places: List<Place>,
    onRename: (names: Map<String, String>) -> Unit,
    onCancel: () -> Unit,
) {
    val old = nameOf(book.path)
    val extension = extensionOf(old)
    val name = rememberTextFieldState(baseOf(old))
    val typed = name.text.toString().trim()
    val bad = badCharactersIn(typed)
    val renamed = fittedName(typed, extension)
    val takes = typed.isNotEmpty() && bad.isEmpty() && !typed.startsWith('.') && renamed != old
    KendaiDialog(
        title = stringResource(R.string.rename_one_title, book.title),
        onDismiss = onCancel,
        buttons = {
            LinkButton(text = stringResource(R.string.cancel), onClick = onCancel)
            InkButton(
                text = stringResource(R.string.action_rename),
                onClick = { onRename(mapOf(book.path to renamed)) },
                enabled = takes,
            )
        },
        scrolls = true,
    ) {
        Text(
            text = stringResource(R.string.rename_one_body, sizeAndPlaces(listOf(book), places)),
            style = MaterialTheme.typography.bodyMedium,
        )
        KendaiField(
            label = stringResource(R.string.rename_name),
            state = name,
            hint =
                when {
                    bad.isNotEmpty() -> stringResource(R.string.rename_bad, bad.joinToString(" "))
                    extension.isNotEmpty() -> stringResource(R.string.rename_extension, extension)
                    else -> null
                },
        )
        LinkButton(
            text = stringResource(R.string.rename_from_details),
            onClick = {
                name.setTextAndPlaceCursorAtEnd(baseOf(nameFromDetails(book, Naming.AuthorTitle)))
            },
        )
    }
}

@Composable
private fun RenameMany(
    books: List<BookItem>,
    places: List<Place>,
    onRename: (names: Map<String, String>) -> Unit,
    onCancel: () -> Unit,
) {
    var naming by rememberSaveable { mutableStateOf(Naming.AuthorTitle) }
    val names =
        remember(books, naming) { books.associate { it.path to nameFromDetails(it, naming) } }
    KendaiDialog(
        title = pluralStringResource(R.plurals.rename_title, books.size, books.size),
        onDismiss = onCancel,
        buttons = {
            LinkButton(text = stringResource(R.string.cancel), onClick = onCancel)
            InkButton(
                text = stringResource(R.string.action_rename),
                onClick = { onRename(names) },
            )
        },
        // Up to 500 books: the list scrolls, and Rename and Cancel stay in sight.
        scrolls = true,
    ) {
        Text(
            text = stringResource(R.string.rename_body, sizeAndPlaces(books, places)),
            style = MaterialTheme.typography.bodyMedium,
        )
        Column(Modifier.selectableGroup()) {
            Naming.entries.forEach { choice ->
                NamingRow(choice, chosen = choice == naming, onChoose = { naming = choice })
            }
        }
        LazyColumn(Modifier.weight(1f, fill = false).ruleAbove()) {
            items(books, key = { it.path }) { book ->
                AskedRow(name = names.getValue(book.path), note = nameOf(book.path))
            }
        }
    }
}

/** One way of naming books from their details, as a radio button. */
@Composable
private fun NamingRow(naming: Naming, chosen: Boolean, onChoose: () -> Unit) =
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = chosen, role = Role.RadioButton, onClick = onChoose),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = chosen, onClick = null)
        Text(
            text =
                stringResource(
                    when (naming) {
                        Naming.AuthorTitle -> R.string.rename_author_title
                        Naming.Title -> R.string.rename_title_only
                    }
                ),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(start = 12.dp),
        )
    }

/** A book a dialog asks about: its [name], and a [note] beside it, as its place. */
@Composable
private fun AskedRow(name: String, note: String, modifier: Modifier = Modifier) =
    Row(
        modifier.fillMaxWidth().ruleUnder().padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = note,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
    }

/**
 * How much [books] hold and where they are, as the dialogs that ask before changing files say it:
 * "12.4 MB: 2 on NAS (Books › Holmes) and 1 on this device (Download)".
 */
@Composable
private fun sizeAndPlaces(books: List<BookItem>, places: List<Place>): String {
    val inPlaces = remember(books, places) { placesOf(books, places, deviceStorageRoot()) }
    val device = stringResource(R.string.files_this_device)
    val parts = inPlaces.map { place ->
        val on =
            pluralStringResource(
                R.plurals.files_on,
                place.count,
                place.count,
                place.server ?: device,
            )
        val folders = place.folders?.joinToString(" › ")?.takeIf { it.isNotEmpty() }
        if (folders == null) on else stringResource(R.string.files_in_folder, on, folders)
    }
    val where =
        if (parts.size < 2) parts.joinToString("")
        else stringResource(R.string.files_and, parts.dropLast(1).joinToString(", "), parts.last())
    return stringResource(R.string.files_size_where, sizeLabel(books.sumOf { it.size }), where)
}

/**
 * The books in one place: its [server]'s name, or null for the device, how many there are, and the
 * [folders] they're all in, or null if they're in more than one.
 */
internal data class InPlace(val server: String?, val count: Int, val folders: List<String>?)

/** Where [books] are, among [places], the place with the most first; the device's top is [root]. */
internal fun placesOf(books: List<BookItem>, places: List<Place>, root: String): List<InPlace> {
    val names = serverNames(places)
    return books
        .groupBy { serverIdOf(it.path) }
        .map { (serverId, inPlace) ->
            val folders = inPlace.map { foldersIn(it.path, root) }.distinct()
            InPlace(serverId?.let { names[it].orEmpty() }, inPlace.size, folders.singleOrNull())
        }
        .sortedByDescending { it.count }
}

/** The folders the file at [path] is in, from the top of its server, or the device's, [root]. */
internal fun foldersIn(path: String, root: String): List<String> =
    if (serverIdOf(path) == null) foldersOf(parentOf(path), root)
    else foldersOf(serverPathOf(parentOf(path)), "/")

/** The servers among [places], their names by their ids. */
private fun serverNames(places: List<Place>): Map<String, String> =
    places.filterIsInstance<Place.OnServer>().associate { it.serverId to it.name }
