package io.github.frankgrobbelaar.kendai.ui.reader

import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import android.provider.DocumentsContract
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
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.places.Highlight
import io.github.frankgrobbelaar.kendai.places.HighlightColour
import io.github.frankgrobbelaar.kendai.places.Marks
import io.github.frankgrobbelaar.kendai.places.locatorOf
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.Menu
import io.github.frankgrobbelaar.kendai.ui.kit.deviceWord
import io.github.frankgrobbelaar.kendai.ui.kit.ruleUnder
import io.github.frankgrobbelaar.kendai.ui.theme.Literata
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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
 * where a highlight is, from the letters of its chapter's text its words take, if they're known.
 * [text] is the book's highlights as exported, which are written through [documents]; and
 * [lettersOf] finds the letters of a fixed-layout page's text that quoted words take.
 */
class Highlighting(
    private val marks: Marks,
    private val fingerprint: String,
    private val scope: CoroutineScope,
    private val documents: ContentResolver,
    private val place: (Locator) -> Locator = { it },
    private val rowOf: (Highlight, letters: IntRange?) -> HighlightRow? = { _, _ -> null },
    private val text: suspend () -> String = { "" },
    private val lettersOf: suspend (Locator) -> IntRange? = { null },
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
            around = ::around,
            lettersOf = lettersOf,
            export = text,
            save = ::save,
        )

    /**
     * The [selected] words as they'll be listed once they're highlighted, in seal to begin with;
     * null until the book is open.
     */
    fun draft(selected: Selected): HighlightRow? =
        rowOf(
            Highlight(NEW_HIGHLIGHT, place(selected.locator), HighlightColour.Seal, note = ""),
            selected.letters,
        )

    /**
     * The highlight the [selected] words are, or lie within, if there's one, found as highlighting
     * them finds it: by their letters, or, where those aren't known, at their very place.
     */
    suspend fun around(selected: Selected): Highlight? =
        marks.highlightAround(fingerprint, place(selected.locator), selected.letters)

    /** Highlights the [selected] words in [colour], with [note]. */
    fun add(selected: Selected, colour: HighlightColour, note: String = "") {
        val placed = place(selected.locator)
        change { marks.highlight(fingerprint, placed, colour, note, selected.letters) }
    }

    /** Gives the highlight [colour] and [note]; a blank note takes its note away. */
    fun edit(id: String, colour: HighlightColour, note: String) = change {
        marks.changeHighlight(id, colour, note)
    }

    fun remove(id: String) = change { marks.removeHighlight(id) }

    /**
     * Writes the book's highlights, as text, to the file the reader chose, at [to], as [saveText]
     * writes: false if they couldn't be.
     */
    suspend fun save(to: Uri): Boolean = saveText(documents, to, io, text)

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
    /** Highlights selected words in a colour, with a note. */
    val add: (Selected, HighlightColour, String) -> Unit,
    /** Gives a highlight, by its id, a colour and a note. */
    val edit: (id: String, colour: HighlightColour, note: String) -> Unit,
    val remove: (id: String) -> Unit,
    /** Selected words as they'll be listed once highlighted; null until the book is open. */
    val draft: (Selected) -> HighlightRow?,
    /** The highlight selected words are, or lie within, if any. */
    val around: suspend (Selected) -> Highlight?,
    /**
     * The letters of a fixed-layout page's text the words a place quotes take, if they're found.
     */
    val lettersOf: suspend (Locator) -> IntRange?,
    /** The book's highlights as text, as they're kept, to save or share. */
    val export: suspend () -> String,
    /**
     * Writes the book's highlights, as text, to the file the reader chose; false if it couldn't.
     */
    val save: suspend (to: Uri) -> Boolean,
)

/** What the note sheet is open for: words about to be highlighted, or a highlight. */
internal sealed interface Noting {
    data class Words(val selected: Selected) : Noting

    data class Highlighted(val id: String) : Noting
}

/**
 * Keeps what the note sheet is open for while the screen turns or Android stops kendai in the
 * background: the words by their place and their letters, a highlight by its id.
 */
internal val NotingSaver: Saver<Noting?, List<String>> =
    Saver(
        save = { noting ->
            when (noting) {
                is Noting.Words -> {
                    val letters = noting.selected.letters
                    listOf(
                        WORDS,
                        noting.selected.locator.toJSON().toString(),
                        letters?.first?.toString().orEmpty(),
                        letters?.last?.toString().orEmpty(),
                    )
                }
                is Noting.Highlighted -> listOf(HIGHLIGHTED, noting.id)
                null -> null
            }
        },
        restore = { saved ->
            when (saved.first()) {
                WORDS -> wordsNoted(saved)
                HIGHLIGHTED -> Noting.Highlighted(saved[1])
                else -> null
            }
        },
    )

/** The words the note sheet was open for, as [NotingSaver] kept them. */
private fun wordsNoted(saved: List<String>): Noting? {
    val locator = locatorOf(saved[1]) ?: return null
    val first = saved.getOrNull(2)?.toIntOrNull()
    val last = saved.getOrNull(3)?.toIntOrNull()
    val letters = if (first != null && last != null) first..last else null
    return Noting.Words(Selected(locator, letters))
}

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
        is Noting.Words -> actions.draft(noting.selected)
        is Noting.Highlighted -> highlights.firstOrNull { it.id == noting.id }
    }

/**
 * The book's highlights, in reading order, as the contents sheet's Highlights tab shows them, as on
 * the design's reading-tools board: how many, then each with its words in its colour, its note, and
 * its chapter and page. A tap goes there; More has Edit, which opens its note, and Remove. Nothing
 * shows until they're read, null till then, so a book with some doesn't say it has none meanwhile.
 */
@Composable
internal fun HighlightsList(
    highlights: ImmutableList<HighlightRow>?,
    onGo: (HighlightRow) -> Unit,
    onEdit: (HighlightRow) -> Unit,
    onRemove: (HighlightRow) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (highlights == null) return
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
        contentPadding = PaddingValues(start = 20.dp, end = 8.dp, bottom = 24.dp),
    ) {
        item(key = SUMMARY) { Summary(highlights) }
        items(highlights, key = { it.id }) { highlight ->
            HighlightItem(
                highlight = highlight,
                onClick = { onGo(highlight) },
                onEdit = { onEdit(highlight) },
                onRemove = { onRemove(highlight) },
            )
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

/**
 * A highlight: its words in its colour, its note if it has one, and where it is, with what can be
 * done with it behind More.
 */
@Composable
private fun HighlightItem(
    highlight: HighlightRow,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier.fillMaxWidth().ruleUnder().clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HighlightText(highlight, Modifier.weight(1f).padding(vertical = 14.dp))
        HighlightMenu(onEdit = onEdit, onRemove = onRemove)
    }
}

/** A highlight's words in its colour, its note if it has one, and where it is. */
@Composable
private fun HighlightText(highlight: HighlightRow, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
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

/** More, for a highlight: edit it in the note sheet, or remove it. */
@Composable
private fun HighlightMenu(onEdit: () -> Unit, onRemove: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(
                KendaiIcons.More,
                contentDescription = stringResource(R.string.reader_highlights_more),
            )
        }
        Menu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.reader_highlights_edit)) },
                onClick = {
                    open = false
                    onEdit()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.reader_highlights_remove)) },
                onClick = {
                    open = false
                    onRemove()
                },
            )
        }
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
 * Export, in the contents sheet's header over the Highlights tab, while it's [enabled]: saves the
 * book's highlights, as [export] has them, as a text file where the reader chooses, through [save],
 * or shares them. The text is made from the highlights as they're kept, not as the screen has them:
 * the file chosen may only arrive once Android has stopped kendai and the book is open again,
 * before the screen has them.
 */
@Composable
internal fun ExportHighlights(
    title: String,
    enabled: Boolean,
    export: suspend () -> String,
    save: suspend (to: Uri) -> Boolean,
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
                    val said =
                        if (save(file)) R.string.reader_export_saved
                        else R.string.reader_export_failed
                    Toast.makeText(context, said, Toast.LENGTH_LONG).show()
                }
            }
        }
    Box(modifier) {
        LinkButton(
            text = stringResource(R.string.reader_export),
            onClick = { open = true },
            enabled = enabled,
            icon = KendaiIcons.Share,
        )
        Menu(expanded = open, onDismissRequest = { open = false }) {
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
                    scope.launch {
                        val subject = resources.getString(R.string.reader_export_subject, title)
                        shareText(context, export(), subject)
                    }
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

/**
 * Writes the text [text] makes to the file the user chose, at [to], through [documents]: one just
 * made for it, so it's opened with "w", which every app's files allow, as "wt" isn't. False if it
 * couldn't be written, and then the file is taken away, so nothing half-written is left; as it is
 * if the save is given up before it's written, as when the screen is left. Once it's being written,
 * it's written.
 */
internal suspend fun saveText(
    documents: ContentResolver,
    to: Uri,
    io: CoroutineDispatcher = Dispatchers.IO,
    text: suspend () -> String,
): Boolean {
    var written = false
    try {
        val made = text()
        withContext(NonCancellable + io) { written = write(documents, made, to) }
    } finally {
        if (!written) withContext(NonCancellable + io) { takeAway(documents, to) }
    }
    return written
}

/**
 * Writes [text] to the file at [to]; false if it can't be. Its app is another, which can fail with
 * any of the exceptions Android hands back from one, not only an [IOException]: as
 * [IllegalStateException], [IllegalArgumentException] or [SecurityException].
 */
private fun write(documents: ContentResolver, text: String, to: Uri): Boolean =
    try {
        val file = documents.openOutputStream(to, "w")
        file?.use { it.write(text.toByteArray()) }
        file != null
    } catch (_: IOException) {
        false
    } catch (_: RuntimeException) {
        false
    }

/**
 * Takes away the file at [to], if its app will. If it won't, there's nothing more to be done: the
 * user is told it wasn't saved either way.
 */
private fun takeAway(documents: ContentResolver, to: Uri) {
    try {
        DocumentsContract.deleteDocument(documents, to)
    } catch (_: FileNotFoundException) {
        // Gone already, or it can't be found to take away.
    } catch (_: RuntimeException) {
        // Its app won't take it away, or can't, saying so as another app can, as for write.
    }
}

/**
 * Shares [text] with the app the reader picks, with a [subject] for those that take one. Android
 * hands text over whole, and fails on much more than a few hundred kilobytes, so longer text, as of
 * a book with many highlights, is handed over as a file instead, from kendai's cache, named by its
 * subject, which the app is let read; or, if the file can't be written, the reader is told so.
 */
internal suspend fun shareText(context: Context, text: String, subject: String? = null) {
    val send = Intent(Intent.ACTION_SEND).setType(TEXT)
    if (text.length > MOST_SHARED_LETTERS) {
        val name = subject ?: context.getString(R.string.reader_selection)
        val shared =
            try {
                withContext(Dispatchers.IO) {
                    val file = sharedFile(File(context.cacheDir, SHARED), text, name)
                    FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                }
            } catch (_: IOException) {
                val said = context.getString(R.string.reader_share_failed, deviceWord(context))
                Toast.makeText(context, said, Toast.LENGTH_LONG).show()
                return
            }
        send.putExtra(Intent.EXTRA_STREAM, shared).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, shared)
    } else {
        send.putExtra(Intent.EXTRA_TEXT, text)
    }
    if (subject != null) send.putExtra(Intent.EXTRA_SUBJECT, subject)
    context.startActivity(Intent.createChooser(send, null))
}

/**
 * [text] in a file named [name], cut short as a file's name must be, in [folder], the cache's for
 * files shared with other apps, which the FileProvider hands them. An app may read a file a while
 * after it's shared, so files are kept a day, and those older than that by [now] are cleared away.
 * Throws an [IOException] if it can't be written.
 */
internal fun sharedFile(
    folder: File,
    text: String,
    name: String,
    now: Long = System.currentTimeMillis(),
): File {
    folder.mkdirs()
    folder
        .listFiles()
        ?.filter { now - it.lastModified() > SHARED_MILLIS }
        ?.forEach {
            it.deleteRecursively()
        }
    val file = File(folder, name.replace('/', '-').cutShort(MOST_NAME_LETTERS) + ".txt")
    file.writeText(text)
    return file
}

/**
 * This text, cut to [most] of Java's characters, without cutting a letter in two: a letter past
 * Unicode's first 65,536, as an emoji, takes two.
 */
internal fun String.cutShort(most: Int): String {
    if (length <= most) return this
    val end = if (this[most - 1].isHighSurrogate()) most - 1 else most
    return substring(0, end)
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

internal const val TEXT = "text/plain"

/**
 * The most text shared as text: Android hands an app's intents over in a few hundred kilobytes at
 * most, two bytes a letter, all told.
 */
private const val MOST_SHARED_LETTERS = 50_000

/** The cache's folder for files shared with other apps, which the FileProvider hands them. */
private const val SHARED = "shared"

/** How long a file shared with another app is kept: a day. */
private const val SHARED_MILLIS = 24 * 60 * 60 * 1_000L

/**
 * The most of Java's characters in a shared file's name: a name may have 255 bytes, and one of
 * Java's characters takes three at most.
 */
private const val MOST_NAME_LETTERS = 80

private const val SUMMARY = "summary"
