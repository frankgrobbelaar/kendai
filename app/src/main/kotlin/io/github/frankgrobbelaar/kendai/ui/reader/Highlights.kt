package io.github.frankgrobbelaar.kendai.ui.reader

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.places.Highlight
import io.github.frankgrobbelaar.kendai.places.HighlightColour
import io.github.frankgrobbelaar.kendai.places.Marks
import io.github.frankgrobbelaar.kendai.places.locatorOf
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.ruleUnder
import io.github.frankgrobbelaar.kendai.ui.theme.Literata
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import java.io.IOException
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.readium.r2.shared.publication.Locator

/**
 * A highlight as the Highlights tab and the note sheet show it: its words, colour and note, and its
 * chapter and page, counting from 1.
 */
@Immutable
data class HighlightRow(
    val id: String,
    val locator: Locator,
    val colour: HighlightColour,
    val note: String,
    val page: Int,
    val chapter: String?,
) {
    val words: String
        get() = locator.text.highlight.orEmpty()
}

/**
 * The reader's highlights in the book with [fingerprint], for its reader to change, as
 * [Bookmarking] changes bookmarks: each change is made in [scope], the app's, in the order they're
 * asked for. Words are placed by [place] first, as finely as the book allows, and [rowOf] says
 * where a highlight is. Exported highlights are written through [documents].
 */
class Highlighting(
    private val marks: Marks,
    private val fingerprint: String,
    private val scope: CoroutineScope,
    private val documents: ContentResolver,
    private val place: (Locator) -> Locator = { it },
    private val rowOf: (Highlight) -> HighlightRow? = { null },
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val changes = Mutex()

    /** The book's highlights, in reading order, as they change. */
    val all: Flow<List<Highlight>>
        get() = marks.highlights(fingerprint)

    /** What the reader's screen asks of highlights, done here. */
    val actions =
        HighlightActions(
            add = ::add,
            edit = ::edit,
            remove = ::remove,
            draft = ::draft,
            save = ::save,
        )

    /**
     * The words at [locator] as they'll be listed once they're highlighted, in seal to begin with;
     * null until the book is open.
     */
    fun draft(locator: Locator): HighlightRow? =
        rowOf(Highlight(NEW_HIGHLIGHT, place(locator), HighlightColour.Seal, note = ""))

    /** Highlights the words at [locator] in [colour], with [note]. */
    fun add(locator: Locator, colour: HighlightColour, note: String = "") {
        val placed = place(locator)
        change { marks.highlight(fingerprint, placed, colour, note) }
    }

    /** Gives the highlight [colour] and [note]; a blank note takes its note away. */
    fun edit(id: String, colour: HighlightColour, note: String) = change {
        marks.changeHighlight(id, colour, note)
    }

    fun remove(id: String) = change { marks.removeHighlight(id) }

    /** Writes [text] to the file the reader chose, at [to]; false if it couldn't be written. */
    suspend fun save(text: String, to: Uri): Boolean =
        withContext(io) {
            try {
                val file = documents.openOutputStream(to, "wt") ?: return@withContext false
                file.use { it.write(text.toByteArray()) }
                true
            } catch (_: IOException) {
                false
            } catch (_: SecurityException) {
                false
            }
        }

    /** Makes [change] after those asked for before it. */
    private fun change(change: suspend () -> Unit) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { changes.withLock { change() } }
    }
}

/** The id of words not highlighted yet, as the note sheet shows them. */
internal const val NEW_HIGHLIGHT = "new"

/** What the reader asks of highlights. */
@Immutable
class HighlightActions(
    /** Highlights the words at a place in a colour, with a note. */
    val add: (Locator, HighlightColour, String) -> Unit,
    /** Gives a highlight, by its id, a colour and a note. */
    val edit: (id: String, colour: HighlightColour, note: String) -> Unit,
    val remove: (id: String) -> Unit,
    /** The words at a place as they'll be listed once highlighted; null until the book is open. */
    val draft: (Locator) -> HighlightRow?,
    /** Writes the highlights, as text, to the file the reader chose; false if it couldn't. */
    val save: suspend (text: String, to: Uri) -> Boolean,
)

/** What the note sheet is open for: words about to be highlighted, or a highlight. */
internal sealed interface Noting {
    data class Words(val locator: Locator) : Noting

    data class Highlighted(val id: String) : Noting
}

/**
 * Keeps what the note sheet is open for while the screen turns or Android stops kendai in the
 * background: the words by their place, a highlight by its id.
 */
internal val NotingSaver: Saver<Noting?, List<String>> =
    Saver(
        save = { noting ->
            when (noting) {
                is Noting.Words -> listOf(WORDS, noting.locator.toJSON().toString())
                is Noting.Highlighted -> listOf(HIGHLIGHTED, noting.id)
                null -> null
            }
        },
        restore = { (kind, value) ->
            when (kind) {
                WORDS -> locatorOf(value)?.let(Noting::Words)
                HIGHLIGHTED -> Noting.Highlighted(value)
                else -> null
            }
        },
    )

private const val WORDS = "words"
private const val HIGHLIGHTED = "highlighted"

/**
 * What the note sheet shows for [noting]: the words as they'll be listed, or the highlight among
 * [highlights]; null while that can't be told, as before the book is open.
 */
internal fun notedRow(
    noting: Noting?,
    highlights: List<HighlightRow>,
    actions: HighlightActions,
): HighlightRow? =
    when (noting) {
        null -> null
        is Noting.Words -> actions.draft(noting.locator)
        is Noting.Highlighted -> highlights.firstOrNull { it.id == noting.id }
    }

/**
 * The book's highlights, in reading order, as the contents sheet's Highlights tab shows them, as on
 * the design's reading-tools board: how many, then each with its words in its colour, its note, and
 * its chapter and page. A tap goes there.
 */
@Composable
internal fun HighlightsList(
    highlights: ImmutableList<HighlightRow>,
    onGo: (HighlightRow) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (highlights.isEmpty()) {
        Text(
            text = stringResource(R.string.reader_no_highlights),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier.padding(20.dp),
        )
        return
    }
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
    ) {
        item(key = SUMMARY) { Summary(highlights) }
        items(highlights, key = { it.id }) { highlight ->
            HighlightItem(highlight, onClick = { onGo(highlight) })
        }
    }
}

/** How many highlights and notes there are, and that they're in reading order. */
@Composable
private fun Summary(highlights: List<HighlightRow>) {
    val count = pluralStringResource(R.plurals.reader_highlights, highlights.size, highlights.size)
    val notes = highlights.count { it.note.isNotBlank() }
    Text(
        text =
            if (notes == 0) stringResource(R.string.reader_highlights_summary, count)
            else
                stringResource(
                    R.string.reader_highlights_notes_summary,
                    count,
                    pluralStringResource(R.plurals.reader_notes, notes, notes),
                ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 12.dp, bottom = 2.dp),
    )
}

/** A highlight: its words in its colour, its note if it has one, and where it is. */
@Composable
private fun HighlightItem(
    highlight: HighlightRow,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .ruleUnder()
                .clickable(onClick = onClick)
                .padding(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = highlighted(highlight.words, highlight.colour),
            style = QUOTE,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        if (highlight.note.isNotBlank()) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(
                    KendaiIcons.Note,
                    contentDescription = null,
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 1.dp).size(16.dp),
                )
                Text(
                    text = highlight.note,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            text = whereOf(highlight),
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
            color = colors.onSurfaceVariant,
        )
    }
}

/** Where a highlight is: its chapter and page, or its page alone. */
@Composable
@ReadOnlyComposable
internal fun whereOf(highlight: HighlightRow): String =
    if (highlight.chapter != null) {
        stringResource(R.string.reader_chapter_page, highlight.chapter, highlight.page)
    } else {
        stringResource(R.string.reader_page_alone, highlight.page)
    }

/**
 * [words] marked in their [colour], as on the page: behind them, or underlined in e-ink, which has
 * no colours.
 */
@Composable
@ReadOnlyComposable
internal fun highlighted(words: String, colour: HighlightColour): AnnotatedString {
    val style =
        if (Washi.eink) SpanStyle(textDecoration = TextDecoration.Underline)
        else SpanStyle(background = colour.soft())
    return AnnotatedString(words, spanStyle = style)
}

/**
 * Export, in the contents sheet's header over the Highlights tab: saves the book's [highlights] as
 * a text file where the reader chooses, through [save], or shares them.
 */
@Composable
internal fun ExportHighlights(
    title: String,
    highlights: ImmutableList<HighlightRow>,
    save: suspend (text: String, to: Uri) -> Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    val saveTo =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(TEXT)) { file ->
            if (file != null) {
                scope.launch {
                    val saved = save(exportText(resources, title, highlights), file)
                    val said =
                        if (saved) R.string.reader_export_saved else R.string.reader_export_failed
                    Toast.makeText(context, said, Toast.LENGTH_LONG).show()
                }
            }
        }
    Box(modifier) {
        LinkButton(
            text = stringResource(R.string.reader_export),
            onClick = { open = true },
            enabled = highlights.isNotEmpty(),
            icon = KendaiIcons.Share,
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.reader_export_save)) },
                onClick = {
                    open = false
                    saveTo.launch(resources.getString(R.string.reader_export_file, title))
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.reader_export_share)) },
                onClick = {
                    open = false
                    shareText(
                        context,
                        exportText(resources, title, highlights),
                        subject = resources.getString(R.string.reader_export_subject, title),
                    )
                },
            )
        }
    }
}

/**
 * The book's [highlights] as plain text, to save or share: the book's [title], then each highlight
 * in reading order, with where it is, its words in quotes, and its note.
 */
internal fun exportText(resources: Resources, title: String, highlights: List<HighlightRow>) =
    buildString {
        append(title).append('\n')
        for (highlight in highlights) {
            val where =
                if (highlight.chapter != null) {
                    resources.getString(
                        R.string.reader_chapter_page,
                        highlight.chapter,
                        highlight.page,
                    )
                } else {
                    resources.getString(R.string.reader_page_alone, highlight.page)
                }
            append('\n').append(where).append('\n')
            append('“').append(highlight.words).append('”').append('\n')
            if (highlight.note.isNotBlank()) {
                append(resources.getString(R.string.reader_export_note, highlight.note))
                    .append('\n')
            }
        }
    }

/** Shares [text] with the app the reader picks, with a [subject] for those that take one. */
internal fun shareText(context: Context, text: String, subject: String? = null) {
    val send = Intent(Intent.ACTION_SEND).setType(TEXT).putExtra(Intent.EXTRA_TEXT, text)
    if (subject != null) send.putExtra(Intent.EXTRA_SUBJECT, subject)
    context.startActivity(Intent.createChooser(send, null))
}

/**
 * The colour's soft tint behind highlighted words in the reader's sheets and menu, from
 * docs/design.md: light on a light look's, and darker on a dark one's, as a highlight is on the
 * page.
 */
@Composable
@ReadOnlyComposable
internal fun HighlightColour.soft(): Color {
    val dark = MaterialTheme.colorScheme.surface.luminance() < HALF_LIGHT
    return when (this) {
        HighlightColour.Seal -> if (dark) Color(0xFF4A2A20) else Color(0xFFF2D9CF)
        HighlightColour.Ochre -> if (dark) Color(0xFF4C3E1E) else Color(0xFFF1E1BD)
        HighlightColour.Sage -> if (dark) Color(0xFF3B4630) else Color(0xFFDDE3D0)
        HighlightColour.Slate -> if (dark) Color(0xFF30394A) else Color(0xFFD9DEE7)
    }
}

/** The colour's darker edge, so the colours are told apart by more than their hue. */
internal val HighlightColour.edge: Color
    get() =
        when (this) {
            HighlightColour.Seal -> Color(0xFFC98E7A)
            HighlightColour.Ochre -> Color(0xFFCFB47A)
            HighlightColour.Sage -> Color(0xFFA9B596)
            HighlightColour.Slate -> Color(0xFFA3AEC0)
        }

/** The colour's name, as TalkBack says it. */
@get:StringRes
internal val HighlightColour.label: Int
    get() =
        when (this) {
            HighlightColour.Seal -> R.string.reader_colour_seal
            HighlightColour.Ochre -> R.string.reader_colour_ochre
            HighlightColour.Sage -> R.string.reader_colour_sage
            HighlightColour.Slate -> R.string.reader_colour_slate
        }

/** Highlighting in the colour, as TalkBack says it. */
@get:StringRes
internal val HighlightColour.highlightLabel: Int
    get() =
        when (this) {
            HighlightColour.Seal -> R.string.reader_highlight_seal
            HighlightColour.Ochre -> R.string.reader_highlight_ochre
            HighlightColour.Sage -> R.string.reader_highlight_sage
            HighlightColour.Slate -> R.string.reader_highlight_slate
        }

/** Highlighted words, in the book's own face. */
internal val QUOTE = TextStyle(fontFamily = Literata, fontSize = 15.sp, lineHeight = 23.sp)

/** Below this, a colour is a dark one's. */
private const val HALF_LIGHT = 0.5f

private const val TEXT = "text/plain"

private const val SUMMARY = "summary"
