package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import io.github.frankgrobbelaar.kendai.ui.convert.UTF_8
import io.github.frankgrobbelaar.kendai.ui.details.MOST_EDITED
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiSheet
import io.github.frankgrobbelaar.kendai.ui.kit.Overline
import io.github.frankgrobbelaar.kendai.ui.kit.SheetTitle

/**
 * What can be done with the chosen [books], as on the design's Every action board: one sheet for
 * one book or many, split by what each action touches. In kendai, that's the one book's Details,
 * putting them in groups, as [grouping] asks, and taking them out of the [group] open, if one is,
 * then marking them a status, starring them or taking their stars away, and hiding them, as
 * [marking] asks, each offered when it would change what [marks] says of one of them, editing their
 * details, and last, exporting their highlights and clearing their reading data, which ask first
 * ([readingActions]), each while [reading] says there's something to export or clear. Among their
 * files, that's renaming them, moving or copying them, keeping them offline, or freeing their room
 * again; sharing them, and for one book, opening it with another app and showing it in its folder,
 * unless the folder view has it open already ([folderShown]), as [outside] does; converting them,
 * and for the one book, cleaning it up, if it's [cleanUp], fixing its details, if it's
 * [fixDetails], and converting it to UTF-8, or reading it as a book, if it's the guide
 * [convertGuide], and last, deleting them, which [frees] that much. Renaming and deleting ask
 * first, as [files] says, and [screens] opens the screen for what else is done to them.
 */
@Composable
fun ActionsSheet(
    books: List<BookItem>,
    conversions: List<Conversion>,
    offline: OfflineChoice,
    onConvert: (BookFormat) -> Unit,
    onKeepOffline: () -> Unit,
    onFreeOffline: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    cleanUp: BookItem? = null,
    fixDetails: BookItem? = null,
    convertGuide: BookItem? = null,
    screens: BookScreens = BookScreens(),
    group: String? = null,
    grouping: Grouping = Grouping(),
    marks: ChosenMarks = ChosenMarks(),
    marking: MarkActions = MarkActions(),
    files: FileActions = FileActions(),
    frees: Long = books.sumOf { it.size },
    reading: ChosenReading = ChosenReading(),
    readingActions: ReadingActions = ReadingActions(),
    outside: OutsideActions = OutsideActions(),
    folderShown: Boolean = false,
) {
    KendaiSheet(onDismiss = onDismiss, modifier = modifier) {
        // Taller than a small screen with every action, so it scrolls.
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                Modifier.padding(bottom = 2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                SheetTitle(titleOf(books))
                Text(
                    text = namesOf(books),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            KendaiActions(
                books = books,
                screens = screens,
                groups = Groups(group, grouping),
                marks = marks,
                marking = marking,
                reading = reading,
                readingActions = readingActions,
            )
            Column {
                Heading(
                    name = stringResource(R.string.actions_files),
                    note = stringResource(R.string.actions_files_body),
                )
                RenameAndMove(books, onRename = files.onRename, onMove = screens.onMove)
                OfflineActions(offline, onKeep = onKeepOffline, onFree = onFreeOffline)
                OutsideRows(books, outside, folderShown)
                conversions.forEach { conversion ->
                    Action(
                        icon = KendaiIcons.Convert,
                        label = stringResource(R.string.action_convert, conversion.into.label),
                        detail = detailOf(conversion, books.size),
                        onClick = { onConvert(conversion.into) },
                    )
                }
                OneBookActions(cleanUp, fixDetails, convertGuide, screens.onOne)
                val tooMany = books.size > MOST_EDITED
                Action(
                    icon = KendaiIcons.Delete,
                    label = stringResource(R.string.action_delete),
                    onClick = files.onDelete,
                    enabled = !tooMany,
                    detail =
                        if (tooMany) stringResource(R.string.action_edit_details_most)
                        else sizeLabel(frees),
                    seal = true,
                )
            }
        }
    }
}

/**
 * What asks once before the chosen books' files are renamed ([onRename]) or deleted ([onDelete]).
 */
class FileActions(val onRename: () -> Unit = {}, val onDelete: () -> Unit = {})

/**
 * Renaming the [books]' files, which asks first ([onRename]), and moving or copying them, which
 * opens a screen ([onMove]): as many at a time as Edit details takes.
 */
@Composable
private fun RenameAndMove(books: List<BookItem>, onRename: () -> Unit, onMove: () -> Unit) {
    val tooMany = books.size > MOST_EDITED
    val most = if (tooMany) stringResource(R.string.action_edit_details_most) else null
    Column {
        Action(
            icon = KendaiIcons.RenameFile,
            label = stringResource(R.string.action_rename),
            onClick = onRename,
            enabled = !tooMany,
            detail = most,
        )
        Action(
            icon = KendaiIcons.MoveOrCopy,
            label = stringResource(R.string.action_move_or_copy),
            onClick = onMove,
            enabled = !tooMany,
            detail = most,
        )
    }
}

/**
 * The one book's Details, which [screens] opens; putting the [books] in groups, and in the group
 * open, moving them out of it into another or taking them out of it, as [groups] asks; marking
 * them, as [marking] asks, what would change one of them by [marks]; editing their details, for as
 * many as Edit details takes, which [screens] opens; and exporting their highlights and clearing
 * their reading data, which ask first ([readingActions]), while [reading] has something of either.
 */
@Composable
private fun KendaiActions(
    books: List<BookItem>,
    screens: BookScreens,
    groups: Groups,
    marks: ChosenMarks,
    marking: MarkActions,
    reading: ChosenReading,
    readingActions: ReadingActions,
) {
    val group = groups.open
    val grouping = groups.grouping
    Column {
        Heading(
            name = stringResource(R.string.actions_kendai),
            note = stringResource(R.string.actions_kendai_body),
        )
        books.singleOrNull()?.let { book ->
            Action(
                icon = KendaiIcons.Info,
                label = stringResource(R.string.action_details),
                onClick = { screens.onOne(book, OneBookAction.Details) },
            )
        }
        Action(
            icon = KendaiIcons.AddToGroup,
            label = stringResource(R.string.action_add_to_group),
            onClick = grouping.onAdd,
        )
        if (group != null) {
            Action(
                icon = KendaiIcons.MoveToGroup,
                label = stringResource(R.string.action_move_to_group),
                onClick = grouping.onMove,
            )
            Action(
                icon = KendaiIcons.Close,
                label = stringResource(R.string.action_remove_from_group, group),
                onClick = grouping.onRemove,
            )
        }
        MarkingActions(marks, marking)
        val tooMany = books.size > MOST_EDITED
        Action(
            icon = KendaiIcons.Rename,
            label = stringResource(R.string.action_edit_details),
            onClick = { screens.onEdit(books) },
            enabled = !tooMany,
            detail = if (tooMany) stringResource(R.string.action_edit_details_most) else null,
        )
        ReadingRows(reading, readingActions)
    }
}

/**
 * Exporting the books' highlights and notes, while [reading] says one has any, and clearing their
 * reading data, while there's some, in the seal's colour, as it can't be undone; both ask first, as
 * [actions] says.
 */
@Composable
private fun ReadingRows(reading: ChosenReading, actions: ReadingActions) {
    val exports = reading.exported.isNotEmpty()
    Column {
        Action(
            icon = KendaiIcons.Export,
            label = stringResource(R.string.action_export),
            onClick = actions.onExport,
            enabled = exports,
            detail = if (exports) null else stringResource(R.string.action_export_none),
        )
        Action(
            icon = KendaiIcons.Erase,
            label = stringResource(R.string.action_clear_reading),
            onClick = actions.onClear,
            enabled = reading.clears,
            detail =
                if (reading.clears) null else stringResource(R.string.action_clear_reading_none),
            seal = true,
        )
    }
}

/**
 * What asks once before the reading the books chosen have left is exported ([onExport]) or
 * forgotten ([onClear]).
 */
class ReadingActions(val onExport: () -> Unit = {}, val onClear: () -> Unit = {})

/**
 * Sharing the [books]' files with another app, as many at a time as Edit details takes; and for one
 * book, as board 8.2 has Details, opening its file in another app, and showing it in its folder,
 * unless the folder view has it open already ([folderShown]), as [outside] does.
 */
@Composable
private fun OutsideRows(books: List<BookItem>, outside: OutsideActions, folderShown: Boolean) {
    val tooMany = books.size > MOST_EDITED
    Column {
        Action(
            icon = KendaiIcons.Share,
            label = stringResource(R.string.action_share),
            onClick = outside.onShare,
            enabled = !tooMany,
            detail = if (tooMany) stringResource(R.string.action_edit_details_most) else null,
        )
        if (books.size == 1) {
            Action(
                icon = KendaiIcons.OpenWith,
                label = stringResource(R.string.action_open_with),
                onClick = outside.onOpenWith,
            )
            if (!folderShown) {
                Action(
                    icon = KendaiIcons.Folder,
                    label = stringResource(R.string.action_show_in_folder),
                    onClick = outside.onShowInFolder,
                )
            }
        }
    }
}

/**
 * What takes the books chosen out of kendai, or to where they are: [onShare] sends their files to
 * another app, [onOpenWith] opens the one book's file in one, and [onShowInFolder] opens the folder
 * view where it is.
 */
class OutsideActions(
    val onShare: () -> Unit = {},
    val onOpenWith: () -> Unit = {},
    val onShowInFolder: () -> Unit = {},
)

/**
 * What opens a screen of its own for the books chosen: [onOne] for what's done to one book,
 * [onEdit] for Edit details, and [onMove] for Move or copy, of the books' files, which each take
 * [MOST_EDITED] at a time.
 */
class BookScreens(
    val onOne: (book: BookItem, action: OneBookAction) -> Unit = { _, _ -> },
    val onEdit: (books: List<BookItem>) -> Unit = {},
    val onMove: () -> Unit = {},
)

/** The group [open], if one is, and putting the books chosen in groups, as [grouping] asks. */
private class Groups(val open: String?, val grouping: Grouping)

/**
 * Marking the books a status by hand, starring them or taking their stars away, and hiding them, as
 * [marking] asks, each offered when it would change one of them, as [marks] says.
 */
@Composable
private fun MarkingActions(marks: ChosenMarks, marking: MarkActions) {
    STATUSES.filter(marks::changes).forEach { status ->
        Action(
            icon = iconOf(status),
            label = markLabel(status),
            onClick = { marking.onMark(status) },
        )
    }
    if (marks.others) {
        Action(
            icon = KendaiIcons.Favourite,
            label = stringResource(R.string.action_favourite),
            onClick = { marking.onFavour(true) },
        )
    }
    if (marks.favourites) {
        Action(
            icon = KendaiIcons.Close,
            label = stringResource(R.string.action_unfavourite),
            onClick = { marking.onFavour(false) },
        )
    }
    Action(
        icon = KendaiIcons.Hide,
        label = stringResource(R.string.action_hide),
        onClick = marking.onHide,
    )
}

/** The statuses the sheet marks books, in its order: the board's Mark finished first. */
private val STATUSES = listOf(ReadingStatus.Finished, ReadingStatus.Reading, ReadingStatus.New)

@Composable
@ReadOnlyComposable
private fun iconOf(status: ReadingStatus): ImageVector =
    when (status) {
        ReadingStatus.New -> KendaiIcons.StartAgain
        ReadingStatus.Reading -> KendaiIcons.Library
        ReadingStatus.Finished -> KendaiIcons.MarkFinished
    }

/** "Mark finished", as the sheet and the selecting bar say it. */
@Composable
internal fun markLabel(status: ReadingStatus): String =
    stringResource(
        when (status) {
            ReadingStatus.New -> R.string.action_mark_new
            ReadingStatus.Reading -> R.string.action_mark_reading
            ReadingStatus.Finished -> R.string.action_mark_finished
        }
    )

/**
 * What's done to one book on its own, each in a screen [onOneBook] opens: converting it to UTF-8,
 * or reading it as a book, if it's the guide [convertGuide], or cleaning it up, if it's [cleanUp],
 * and fixing its details, if it's [fixDetails], both in Clean up.
 */
@Composable
private fun OneBookActions(
    cleanUp: BookItem?,
    fixDetails: BookItem?,
    convertGuide: BookItem?,
    onOneBook: (book: BookItem, action: OneBookAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        if (convertGuide != null) {
            Action(
                icon = KendaiIcons.Convert,
                label = stringResource(R.string.action_convert, UTF_8),
                detail = stringResource(R.string.action_convert_guide_detail),
                onClick = { onOneBook(convertGuide, OneBookAction.ConvertGuide) },
            )
            Action(
                icon = KendaiIcons.Library,
                label = stringResource(R.string.action_read_as_book),
                detail = stringResource(R.string.action_read_as_book_detail),
                onClick = { onOneBook(convertGuide, OneBookAction.ReadAsBook) },
            )
        }
        if (cleanUp != null) {
            Action(
                icon = KendaiIcons.CleanUp,
                label = stringResource(R.string.action_clean_up),
                detail = stringResource(R.string.action_clean_up_detail),
                onClick = { onOneBook(cleanUp, OneBookAction.CleanUp) },
            )
        }
        if (fixDetails != null) {
            Action(
                icon = KendaiIcons.Note,
                label = stringResource(R.string.action_fix_details),
                detail = stringResource(R.string.action_fix_details_detail),
                onClick = { onOneBook(fixDetails, OneBookAction.FixDetails) },
            )
        }
    }
}

/** What's done to the one book chosen, each in a screen of its own. */
enum class OneBookAction {
    /** Its details, as the library knows them. */
    Details,
    CleanUp,

    /** Clean up for the book's details alone. */
    FixDetails,

    /** Convert to UTF-8, for a guide written in an older encoding. */
    ConvertGuide,

    /** Read as a book, for a guide: in Readium's reader, converted as Markdown is. */
    ReadAsBook,
}

/** Keep offline for the chosen books not kept yet, and freeing the room of those kept. */
@Composable
private fun OfflineActions(
    offline: OfflineChoice,
    onKeep: () -> Unit,
    onFree: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        if (offline.keep.isNotEmpty()) {
            Action(
                icon = KendaiIcons.KeepOffline,
                label = stringResource(R.string.action_keep_offline),
                detail = keepingDetail(offline),
                onClick = onKeep,
            )
        }
        if (offline.free.isNotEmpty()) {
            Action(
                icon = KendaiIcons.Close,
                label = pluralStringResource(R.plurals.action_free_offline, offline.free.size),
                detail = sizeLabel(offline.free.sumOf { it.size }),
                onClick = onFree,
            )
        }
    }
}

/** A part of the sheet: its name, and a note on what its actions touch. */
@Composable
private fun Heading(name: String, note: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Overline(text = name, modifier = Modifier.weight(1f).alignByBaseline())
        Text(
            text = note,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.alignByBaseline(),
        )
    }
}

/**
 * What the actions sheet does with the books chosen about groups: asks which groups to [onAdd] them
 * to or [onMove] them into, or takes them out of the group open, by [onRemove].
 */
class Grouping(
    val onAdd: () -> Unit = {},
    val onMove: () -> Unit = {},
    val onRemove: () -> Unit = {},
)

/**
 * What the actions sheet marks the books chosen: a status by hand ([onMark]), starred or not
 * ([onFavour]), or hidden ([onHide]).
 */
class MarkActions(
    val onMark: (ReadingStatus) -> Unit = {},
    val onFavour: (favourite: Boolean) -> Unit = {},
    val onHide: () -> Unit = {},
)

/**
 * One action: its icon and name, and what it would act on, if that needs saying, or why it can't be
 * taken, when it isn't [enabled]. One that can't be undone, as Delete, is in the [seal]'s colour.
 */
@Composable
private fun Action(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
    enabled: Boolean = true,
    seal: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val ink =
            when {
                !enabled -> colors.onSurfaceVariant
                seal -> colors.primary
                else -> colors.onSurface
            }
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = ink)
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (seal) FontWeight.SemiBold else null,
            color = ink,
            modifier = Modifier.weight(1f),
        )
        if (detail != null) {
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The sheet's title, as the questions it asks name the books too: the one book's, or how many. */
@Composable
internal fun titleOf(books: List<BookItem>): String =
    books.singleOrNull()?.title
        ?: pluralStringResource(R.plurals.count_books, books.size, books.size)

/** Under the title: the one book's line, or the first two books' titles. */
@Composable
private fun namesOf(books: List<BookItem>): String =
    when (books.size) {
        0 -> ""
        1 -> books.single().meta
        2 -> stringResource(R.string.actions_two, books[0].title, books[1].title)
        else -> {
            val more = books.size - 2
            pluralStringResource(R.plurals.actions_many, more, books[0].title, books[1].title, more)
        }
    }

/** "2 on NAS", or "3 on 2 servers": the books Keep offline would keep, and where they are. */
@Composable
private fun keepingDetail(offline: OfflineChoice): String {
    val count = offline.keep.size
    return offline.servers.singleOrNull()?.let {
        pluralStringResource(R.plurals.action_keep_offline_on, count, count, it)
    }
        ?: pluralStringResource(
            R.plurals.action_keep_offline_servers,
            count,
            count,
            offline.servers.size,
        )
}

/**
 * "1 FB2 book", or how many books when they're in different formats; for a Kindle's format, which
 * Kindles it suits, after how many books convert if not all the [chosen] ones do.
 */
@Composable
private fun detailOf(conversion: Conversion, chosen: Int): String {
    val count = conversion.books.size
    val from = conversion.from
    val books =
        if (from != null) {
            pluralStringResource(R.plurals.action_convert_detail, count, count, from.label)
        } else {
            pluralStringResource(R.plurals.count_books, count, count)
        }
    val kindles =
        when (conversion.into) {
            BookFormat.Mobi -> R.string.action_convert_mobi_detail
            BookFormat.Azw3 -> R.string.action_convert_azw3_detail
            else -> null
        }
    return when {
        kindles == null -> books
        count == chosen -> stringResource(kindles)
        else -> stringResource(R.string.action_convert_some, books, stringResource(kindles))
    }
}
