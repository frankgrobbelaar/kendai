package io.github.frankgrobbelaar.kendai.ui.library

import android.content.res.Resources
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.places.ExportedHighlight
import io.github.frankgrobbelaar.kendai.ui.kit.InkButton
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiDialog
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.RuleButton
import io.github.frankgrobbelaar.kendai.ui.kit.SealButton
import io.github.frankgrobbelaar.kendai.ui.reader.TEXT
import io.github.frankgrobbelaar.kendai.ui.reader.saveText
import io.github.frankgrobbelaar.kendai.ui.reader.shareText
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The question asked once about what reading has left of the books chosen. */
enum class ReadingQuestion {
    Clear,
    Export,
}

/**
 * What's done with what reading has left of the books chosen, once asked: [onClear] forgets it;
 * Export writes out their highlights, as [exported] reads them, and once they're saved or shared,
 * [onExported] is told.
 */
class ReadingChanges(
    val onClear: () -> Unit = {},
    val exported: suspend () -> List<ExportedBook> = { emptyList() },
    val onExported: () -> Unit = {},
)

/**
 * The [question] asked once about what reading has left of the books chosen in [state], which
 * closes ([onClose]) as it's answered, and [changes] it if the answer's yes.
 */
@Composable
internal fun ReadingQuestions(
    question: ReadingQuestion,
    state: LibraryUiState,
    changes: ReadingChanges,
    onClose: () -> Unit,
) {
    val books = remember(state.chosen) { state.chosen.distinctBy { it.fingerprint } }
    when (question) {
        ReadingQuestion.Clear ->
            ClearReadingDialog(
                books = books,
                reading = state.chosenReading,
                onClear = {
                    onClose()
                    changes.onClear()
                },
                onCancel = onClose,
            )
        ReadingQuestion.Export ->
            ExportDialog(
                books = books,
                reading = state.chosenReading,
                changes = changes,
                onClose = onClose,
            )
    }
}

/**
 * Asked once before what reading has left of [books] is forgotten for good: how many highlights,
 * notes and bookmarks go, as [reading] counts them, and where they were left; that they're new
 * again, keeping what else kendai knows of them; and that it can't be undone.
 */
@Composable
private fun ClearReadingDialog(
    books: List<BookItem>,
    reading: ChosenReading,
    onClear: () -> Unit,
    onCancel: () -> Unit,
) {
    KendaiDialog(
        title = stringResource(R.string.clear_title),
        onDismiss = onCancel,
        buttons = {
            LinkButton(text = stringResource(R.string.cancel), onClick = onCancel)
            SealButton(text = stringResource(R.string.clear_button), onClick = onClear)
        },
    ) {
        val lost = lostOf(reading)
        if (lost.isNotEmpty()) {
            Text(
                text = stringResource(R.string.clear_body, titleOf(books), lost),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Text(
            text =
                stringResource(
                    if (books.size == 1) R.string.clear_after_one else R.string.clear_after
                ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * "12 highlights, 4 notes, 2 bookmarks and where you left off": what Clear reading data forgets of
 * the books, as [reading] counts it; empty while there's nothing.
 */
@Composable
private fun lostOf(reading: ChosenReading): String {
    val highlights =
        pluralStringResource(R.plurals.clear_highlights, reading.highlights, reading.highlights)
    val notes = pluralStringResource(R.plurals.clear_notes, reading.notes, reading.notes)
    val bookmarks =
        pluralStringResource(R.plurals.clear_bookmarks, reading.bookmarks, reading.bookmarks)
    val place = stringResource(R.string.clear_place)
    val parts =
        listOfNotNull(
            highlights.takeIf { reading.highlights > 0 },
            notes.takeIf { reading.notes > 0 },
            bookmarks.takeIf { reading.bookmarks > 0 },
            place.takeIf { reading.placed > 0 },
        )
    return if (parts.size < 2) parts.joinToString("")
    else stringResource(R.string.files_and, parts.dropLast(1).joinToString(", "), parts.last())
}

/**
 * Export highlights and notes, for the [books] chosen: how many highlights go into the text file,
 * and which books are left out with none; then it's saved where the user chooses, or shared, and
 * closes ([onClose]). The highlights are read once, as it opens, as [changes] has them, so what it
 * says is what's written: a book whose highlights can't be read back is left out too. Until they're
 * in, what [reading] counted stands in, with nothing yet to save or share.
 */
@Composable
private fun ExportDialog(
    books: List<BookItem>,
    reading: ChosenReading,
    changes: ReadingChanges,
    onClose: () -> Unit,
) {
    val read = readOnce(changes)
    val written = read.orEmpty()
    val exported = read?.map { it.book } ?: reading.exported
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    // While the highlights are being saved or shared, neither's asked for again.
    var busy by remember { mutableStateOf(false) }
    val from = titleOf(exported)
    fun done() {
        onClose()
        changes.onExported()
    }
    val saveTo =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(TEXT)) { file ->
            if (file != null) {
                scope.launch {
                    busy = true
                    val saved =
                        saveText(context.contentResolver, file) { textOf(resources, written) }
                    busy = false
                    val said =
                        if (saved) R.string.reader_export_saved else R.string.reader_export_failed
                    Toast.makeText(context, said, Toast.LENGTH_LONG).show()
                    if (saved) done()
                }
            }
        }
    KendaiDialog(
        title = stringResource(R.string.export_title),
        onDismiss = onClose,
        buttons = {
            LinkButton(text = stringResource(R.string.cancel), onClick = onClose)
            RuleButton(
                text = stringResource(R.string.action_share),
                enabled = !busy && written.isNotEmpty(),
                onClick = {
                    scope.launch {
                        busy = true
                        val subject = resources.getString(R.string.reader_export_subject, from)
                        shareText(context, textOf(resources, written), subject)
                        busy = false
                        done()
                    }
                },
            )
            InkButton(
                text = stringResource(R.string.save),
                enabled = !busy && written.isNotEmpty(),
                onClick = { saveTo.launch(resources.getString(R.string.reader_export_file, from)) },
            )
        },
    ) {
        if (exported.isNotEmpty()) {
            Text(
                text = stringResource(R.string.export_body, highlightsOf(reading, read), from),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        LeftOut(books, counted = reading.exported, exported = exported)
    }
}

/** The highlights [changes] has for Export, read once, as it opens: null until they're in. */
@Composable
private fun readOnce(changes: ReadingChanges): List<ExportedBook>? =
    produceState<List<ExportedBook>?>(initialValue = null) { value = changes.exported() }.value

/**
 * "12 highlights (4 with notes)": the highlights Export writes, those [read], once they are, or
 * else as [reading] counted them.
 */
@Composable
private fun highlightsOf(reading: ChosenReading, read: List<ExportedBook>?): String {
    val count = read?.sumOf { it.highlights.size } ?: reading.highlights
    val notes =
        read?.sumOf { book -> book.highlights.count { it.note.isNotBlank() } } ?: reading.notes
    val highlights = pluralStringResource(R.plurals.export_highlights, count, count)
    return if (notes == 0) highlights
    else pluralStringResource(R.plurals.export_notes, notes, highlights, notes)
}

/** The [books]' highlights as [exportText] writes them, made off the main thread. */
private suspend fun textOf(resources: Resources, books: List<ExportedBook>): String =
    withContext(Dispatchers.Default) { exportText(resources, books) }

/**
 * Which of the [books] chosen Export leaves out, if any aren't [exported]: those with no
 * highlights, and those [counted] with some, none of which can be read back.
 */
@Composable
private fun LeftOut(books: List<BookItem>, counted: List<BookItem>, exported: List<BookItem>) {
    val (unreadable, none) =
        remember(books, counted, exported) {
            val with = exported.mapTo(HashSet()) { it.fingerprint }
            val some = counted.mapTo(HashSet()) { it.fingerprint }
            books.filterNot { it.fingerprint in with }.partition { it.fingerprint in some }
        }
    if (none.isEmpty() && unreadable.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        LeftOutLine(none, R.string.export_left_out_one, R.string.export_left_out)
        LeftOutLine(unreadable, R.string.export_unreadable_one, R.string.export_unreadable)
    }
}

/**
 * That the [books] are left out, in [one]'s words for one book or [several]'s, if there are any.
 */
@Composable
private fun LeftOutLine(books: List<BookItem>, @StringRes one: Int, @StringRes several: Int) {
    if (books.isEmpty()) return
    Text(
        text =
            stringResource(if (books.size == 1) one else several, namesOf(books.map { it.title })),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** "Kokoro", "Kokoro and Moby-Dick", or "Kokoro and 3 more". */
@Composable
internal fun namesOf(titles: List<String>): String =
    when (titles.size) {
        1 -> titles.single()
        2 -> stringResource(R.string.files_and, titles[0], titles[1])
        else ->
            pluralStringResource(R.plurals.names_more, titles.size - 1, titles[0], titles.size - 1)
    }

/**
 * The [books]' highlights as plain text, to save or share: a part for each book, its title and
 * author, then each of its highlights in reading order, with where it is, its words in quotes, and
 * its note, as the reader's Export writes one book's.
 */
internal fun exportText(resources: Resources, books: List<ExportedBook>): String =
    books.joinToString("\n\n") { (book, highlights) ->
        buildString {
            append(book.title).append('\n')
            if (book.author.isNotBlank()) append(book.author).append('\n')
            for (highlight in highlights) {
                append('\n').append(whereOf(resources, highlight)).append('\n')
                append('“').append(highlight.words).append('”').append('\n')
                if (highlight.note.isNotBlank()) {
                    append(resources.getString(R.string.reader_export_note, highlight.note))
                        .append('\n')
                }
            }
        }
    }

/**
 * Where [highlight] is: its page in a PDF or a comic, or how far through the book, as the library
 * knows it without opening the book, which its chapters' names would take.
 */
private fun whereOf(resources: Resources, highlight: ExportedHighlight): String =
    highlight.page?.let { resources.getString(R.string.reader_page_alone, it) }
        ?: resources.getString(
            R.string.export_through,
            (highlight.progression * PERCENT).roundToInt(),
        )

private const val PERCENT = 100
