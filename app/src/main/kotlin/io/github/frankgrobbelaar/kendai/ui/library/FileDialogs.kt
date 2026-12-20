package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.runtime.Immutable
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
                books = state.chosenFiles,
                places = state.places,
                onDelete = {
                    onClose()
                    changes.onDelete()
                },
                onCancel = onClose,
            )
        FileQuestion.Rename ->
            RenameBooksDialog(
                books = state.chosenFiles,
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
 * Asked once before [books], each by its files, are deleted for good, as on the design's board:
 * what, how much, and where, each file named with its place, among [places].
 */
@Composable
internal fun DeleteBooksDialog(
    books: List<List<BookItem>>,
    places: List<Place>,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    val files = remember(books) { filesIn(books) }
    KendaiDialog(
        title =
            books.singleOrNull()?.let {
                stringResource(R.string.delete_one_title, it.first().title)
            } ?: pluralStringResource(R.plurals.delete_title, books.size, books.size),
        onDismiss = onCancel,
        buttons = {
            LinkButton(text = stringResource(R.string.cancel), onClick = onCancel)
            SealButton(text = stringResource(R.string.action_delete), onClick = onDelete)
        },
        // Up to 500 books: the list scrolls, and Delete and Cancel stay in sight.
        scrolls = true,
    ) {
        Text(
            text =
                stringResource(R.string.delete_body, sizeAndPlaces(files.map { it.file }, places)),
            style = MaterialTheme.typography.bodyMedium,
        )
        val names = remember(places) { serverNames(places) }
        LazyColumn(Modifier.weight(1f, fill = false).ruleAbove()) {
            items(files, key = { it.file.path }) { (file, several) ->
                AskedRow(name = file.title, note = placeOf(file.path, names, several))
            }
        }
    }
}

/**
 * Asked once before [books]' files are renamed, each book by its files: for one book, the name to
 * give them, each keeping its extension; for several, names made from their details, as "Author –
 * Title", each shown.
 */
@Composable
internal fun RenameBooksDialog(
    books: List<List<BookItem>>,
    places: List<Place>,
    onRename: (names: Map<String, String>) -> Unit,
    onCancel: () -> Unit,
) {
    val one = books.singleOrNull()
    if (one != null) RenameOne(one, places, onRename, onCancel)
    else RenameMany(books, places, onRename, onCancel)
}

/**
 * A file a dialog asks about, and whether it's one of [several] files of its book, so its row says
 * which folder it's in too.
 */
@Immutable internal data class AskedFile(val file: BookItem, val several: Boolean)

/** Every file of [books], each book's together. */
private fun filesIn(books: List<List<BookItem>>): List<AskedFile> = books.flatMap { files ->
    files.map { AskedFile(it, several = files.size > 1) }
}

/**
 * The name typed for a file whose extension is [extension], which it keeps: "Kokoro" and
 * "Kokoro.epub" both name "Kokoro.epub".
 */
internal fun typedName(typed: String, extension: String): String {
    val base =
        if (extension.isNotEmpty() && typed.endsWith(".$extension", ignoreCase = true)) {
            typed.dropLast(extension.length + 1).trimEnd()
        } else {
            typed
        }
    return fittedName(base, extension)
}

/** How books' files are named from their details. */
enum class Naming {
    AuthorTitle,
    /** "Author – Series N – Title", for a book with a series; as [AuthorTitle] for one without. */
    AuthorSeriesTitle,
    Title,
}

/**
 * The name [book]'s file takes from its details, as [naming] says, keeping its extension: what it
 * doesn't have, as an author, is left out.
 */
internal fun nameFromDetails(book: BookItem, naming: Naming): String {
    val old = nameOf(book.path)
    val series = if (book.series.isBlank()) "" else "${book.series} ${book.seriesNumber}".trim()
    val parts =
        when (naming) {
            Naming.AuthorTitle -> listOf(book.author, book.title)
            Naming.AuthorSeriesTitle -> listOf(book.author, series, book.title)
            Naming.Title -> listOf(book.title)
        }
    val details = parts.filter { it.isNotBlank() }.joinToString(" – ")
    return fittedName(cleanName(details).ifEmpty { baseOf(old) }, extensionOf(old))
}

/** The ways [books] can be named from their details: with their series only if one has one. */
private fun namingsFor(books: List<BookItem>): List<Naming> {
    val inSeries = books.any { it.series.isNotBlank() }
    return Naming.entries.filter { it != Naming.AuthorSeriesTitle || inSeries }
}

/** Renaming one book's [files], each to the name typed, keeping its own extension. */
@Composable
private fun RenameOne(
    files: List<BookItem>,
    places: List<Place>,
    onRename: (names: Map<String, String>) -> Unit,
    onCancel: () -> Unit,
) {
    val book = files.first()
    val old = nameOf(book.path)
    // Said if every file has it, as one book's files do but for a copy renamed by hand.
    val extension = files.map { extensionOf(nameOf(it.path)) }.distinct().singleOrNull().orEmpty()
    val name = rememberTextFieldState(baseOf(old))
    val typed = name.text.toString().trim()
    val bad = badCharactersIn(typed)
    val names = files.associate { it.path to typedName(typed, extensionOf(nameOf(it.path))) }
    val takes =
        typed.isNotEmpty() &&
            bad.isEmpty() &&
            !typed.startsWith('.') &&
            names.any { (path, renamed) -> renamed != nameOf(path) }
    KendaiDialog(
        title = stringResource(R.string.rename_one_title, book.title),
        onDismiss = onCancel,
        buttons = {
            LinkButton(text = stringResource(R.string.cancel), onClick = onCancel)
            InkButton(
                text = stringResource(R.string.action_rename),
                onClick = { onRename(names) },
                enabled = takes,
            )
        },
        // Only a list of files needs the dialog to leave room for it; without one the dialog
        // scrolls whole, so the field can come into sight with the keyboard up.
        scrolls = files.size > 1,
    ) {
        Text(
            text = stringResource(R.string.rename_one_body, sizeAndPlaces(files, places)),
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
        if (book.series.isNotBlank()) {
            LinkButton(
                text = stringResource(R.string.rename_from_details_series),
                onClick = {
                    val named = nameFromDetails(book, Naming.AuthorSeriesTitle)
                    name.setTextAndPlaceCursorAtEnd(baseOf(named))
                },
            )
        }
        // A book with several files renames them all, each shown where it is.
        if (files.size > 1) RenamedFiles(filesIn(listOf(files)), names, places)
    }
}

/** Renaming several [books]' files, each book by its files, from their details. */
@Composable
private fun RenameMany(
    books: List<List<BookItem>>,
    places: List<Place>,
    onRename: (names: Map<String, String>) -> Unit,
    onCancel: () -> Unit,
) {
    var naming by rememberSaveable { mutableStateOf(Naming.AuthorTitle) }
    val files = remember(books) { filesIn(books) }
    val namings = remember(files) { namingsFor(files.map { it.file }) }
    val names =
        remember(files, naming) {
            files.associate { (file) -> file.path to nameFromDetails(file, naming) }
        }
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
            text =
                stringResource(R.string.rename_body, sizeAndPlaces(files.map { it.file }, places)),
            style = MaterialTheme.typography.bodyMedium,
        )
        Column(Modifier.selectableGroup()) {
            namings.forEach { choice ->
                NamingRow(choice, chosen = choice == naming, onChoose = { naming = choice })
            }
        }
        RenamedFiles(files, names, places)
    }
}

/**
 * The [files] a rename gives the [names], each beside its name now, and where it is too if it's one
 * of several of its book's.
 */
@Composable
private fun ColumnScope.RenamedFiles(
    files: List<AskedFile>,
    names: Map<String, String>,
    places: List<Place>,
) {
    val servers = remember(places) { serverNames(places) }
    LazyColumn(Modifier.weight(1f, fill = false).ruleAbove()) {
        items(files, key = { it.file.path }) { (file, several) ->
            val old = nameOf(file.path)
            AskedRow(
                name = names.getValue(file.path),
                note = if (several) "$old · ${placeOf(file.path, servers, true)}" else old,
            )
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
                        Naming.AuthorSeriesTitle -> R.string.rename_author_series_title
                        Naming.Title -> R.string.rename_title_only
                    }
                ),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(start = 12.dp),
        )
    }

/**
 * Where the file at [path] is, as a dialog's row says it: its server's name, by [servers], or this
 * device; and the folders it's in too, as "NAS › Books › Holmes", if it's one of [several] files of
 * its book, to tell them apart.
 */
@Composable
private fun placeOf(path: String, servers: Map<String, String>, several: Boolean): String {
    val place =
        serverIdOf(path)?.let { servers[it].orEmpty() }
            ?: stringResource(R.string.folders_add_device)
    if (!several) return place
    return (listOf(place) + foldersIn(path, deviceStorageRoot())).joinToString(" › ")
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
private fun sizeAndPlaces(books: List<BookItem>, places: List<Place>): String =
    stringResource(
        R.string.files_size_where,
        sizeLabel(books.sumOf { it.size }),
        placesNamed(books.map { it.path }, places),
    )

/**
 * Where the files at [paths] are, among [places], the place with most first: "2 on NAS (Books ›
 * Holmes) and 1 on this device (Download)", or, not [counted], "NAS (Books › Holmes) and this
 * device (Download)".
 */
@Composable
internal fun placesNamed(
    paths: List<String>,
    places: List<Place>,
    counted: Boolean = true,
): String {
    val inPlaces = remember(paths, places) { placesOf(paths, places, deviceStorageRoot()) }
    val device = stringResource(R.string.files_this_device)
    val parts = inPlaces.map { place ->
        val name = place.server ?: device
        val on =
            if (counted) pluralStringResource(R.plurals.files_on, place.count, place.count, name)
            else name
        val folders = place.folders?.joinToString(" › ")?.takeIf { it.isNotEmpty() }
        if (folders == null) on else stringResource(R.string.files_in_folder, on, folders)
    }
    return if (parts.size < 2) parts.joinToString("")
    else stringResource(R.string.files_and, parts.dropLast(1).joinToString(", "), parts.last())
}

/**
 * The books in one place: its [server]'s name, or null for the device, how many there are, and the
 * [folders] they're all in, or null if they're in more than one.
 */
internal data class InPlace(val server: String?, val count: Int, val folders: List<String>?)

/**
 * Where the files at [paths] are, among [places], the place with the most first; the device's top
 * is [root].
 */
internal fun placesOf(paths: List<String>, places: List<Place>, root: String): List<InPlace> {
    val names = serverNames(places)
    return paths
        .groupBy { serverIdOf(it) }
        .map { (serverId, inPlace) ->
            val folders = inPlace.map { foldersIn(it, root) }.distinct()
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
