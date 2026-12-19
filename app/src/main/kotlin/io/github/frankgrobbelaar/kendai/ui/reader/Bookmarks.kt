package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.places.Bookmark
import io.github.frankgrobbelaar.kendai.places.Marks
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.Menu
import io.github.frankgrobbelaar.kendai.ui.kit.ruleUnder
import io.github.frankgrobbelaar.kendai.ui.theme.Literata
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.readium.r2.shared.publication.Locator

/**
 * A bookmark as the Bookmarks tab shows it: its name, the first words on its page, and its chapter
 * and page, counting from 1; or, in a guide, which [countsLines], its section and line.
 */
@Immutable
data class BookmarkRow(
    val id: String,
    val locator: Locator,
    val name: String,
    val excerpt: String,
    val page: Int,
    val chapter: String?,
    val countsLines: Boolean = false,
)

/**
 * The reader's bookmarks in the book with [fingerprint], for its reader to change: each change is
 * made in [scope], the app's, so it's made even if the book is left at once, and in the order
 * they're asked for. Each place marked is placed by [place] first, as finely as the book allows.
 * [wordsAt] reads the first words of a page from the book, for a page that can't be asked for them,
 * in [reading], the reader's.
 */
class Bookmarking(
    private val marks: Marks,
    private val fingerprint: String,
    private val scope: CoroutineScope,
    private val place: (Locator) -> Locator = { it },
    private val reading: CoroutineScope = scope,
    private val wordsAt: suspend (Locator) -> String = { "" },
) {
    private val changes = Mutex()

    /** The book's bookmarks, in reading order, as they change. */
    val all: Flow<List<Bookmark>>
        get() = marks.bookmarks(fingerprint)

    /**
     * Marks the page at [locator], which starts with [excerpt] if that's known, unless it's marked
     * there already.
     */
    fun add(locator: Locator, excerpt: String = "") {
        val placed = place(locator)
        change { marks.bookmark(fingerprint, placed, excerpt) }
    }

    /** Says the page marked at [locator] starts with [excerpt], once that's been read off it. */
    fun describe(locator: Locator, excerpt: String) {
        val placed = place(locator)
        change { marks.describe(fingerprint, placed, excerpt) }
    }

    /**
     * Says the page marked at [locator] starts with the words [wordsAt] reads, if it has any, as a
     * fixed-layout page's are read. They're read in [reading], so they still come if the screen
     * turns meanwhile, and are no longer read once the reader's left.
     */
    fun describePage(locator: Locator) {
        reading.launch {
            val words = wordsAt(locator)
            if (words.isNotEmpty()) describe(locator, words)
        }
    }

    fun rename(id: String, name: String) = change { marks.name(id, name) }

    fun remove(ids: List<String>) = change { marks.remove(ids) }

    /**
     * Makes [change] after those asked for before it: each takes its turn as it's asked for, so a
     * page's words never arrive before the page is marked.
     */
    private fun change(change: suspend () -> Unit) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { changes.withLock { change() } }
    }
}

/** What the Bookmarks tab asks for. */
@Immutable
class BookmarkActions(
    /** Names a bookmark, by its id; a blank name takes its name away. */
    val rename: (id: String, name: String) -> Unit,
    val remove: (ids: List<String>) -> Unit,
)

/**
 * The book's bookmarks, in reading order, as the contents sheet's Bookmarks tab shows them: a tap
 * goes to one, and each can be renamed or removed.
 */
@Composable
internal fun BookmarksList(
    bookmarks: ImmutableList<BookmarkRow>,
    actions: BookmarkActions,
    onGo: (BookmarkRow) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (bookmarks.isEmpty()) {
        Text(
            text = stringResource(R.string.reader_no_bookmarks),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier.padding(20.dp),
        )
        return
    }
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(start = 20.dp, end = 8.dp, bottom = 24.dp),
    ) {
        items(bookmarks, key = { it.id }) { bookmark ->
            if (bookmark.id == renaming) {
                Renaming(
                    name = bookmark.name,
                    onSave = { name ->
                        actions.rename(bookmark.id, name)
                        renaming = null
                    },
                    onCancel = { renaming = null },
                )
            } else {
                BookmarkItem(
                    bookmark = bookmark,
                    onGo = { onGo(bookmark) },
                    onRename = { renaming = bookmark.id },
                    onRemove = { actions.remove(listOf(bookmark.id)) },
                )
            }
        }
    }
}

/**
 * A bookmark: its name if it has one, the first words on its page, and where it is, with what can
 * be done with it behind More. A page with no words to show, such as a PDF's, goes by its number
 * unless it has a name.
 */
@Composable
private fun BookmarkItem(
    bookmark: BookmarkRow,
    onGo: () -> Unit,
    onRename: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val page =
        stringResource(
            if (bookmark.countsLines) R.string.reader_line_alone else R.string.reader_page_alone,
            bookmark.page,
        )
    val byNumber = bookmark.name.isBlank() && bookmark.excerpt.isBlank()
    val title = if (byNumber) page else bookmark.name
    val where = whereOf(bookmark, page, byNumber)
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .ruleUnder()
                .clickable(role = Role.Button, onClick = onGo)
                .heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f).padding(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (title.isNotBlank()) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (bookmark.excerpt.isNotBlank()) {
                Text(
                    text = bookmark.excerpt,
                    style = EXCERPT,
                    color =
                        if (bookmark.name.isBlank()) colors.onSurface else colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (where != null) {
                Text(
                    text = where,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                    color = colors.onSurfaceVariant,
                )
            }
        }
        BookmarkMenu(onRename = onRename, onRemove = onRemove)
    }
}

/**
 * Where a bookmark is: its chapter and [page], or a guide's section and line; for one that goes
 * [byNumber], its chapter alone, if it has one.
 */
@Composable
@ReadOnlyComposable
private fun whereOf(bookmark: BookmarkRow, page: String, byNumber: Boolean): String? =
    when {
        byNumber -> bookmark.chapter
        bookmark.chapter != null ->
            stringResource(
                if (bookmark.countsLines) R.string.reader_section_line
                else R.string.reader_chapter_page,
                bookmark.chapter,
                bookmark.page,
            )
        else -> page
    }

/** More, for a bookmark: rename it or remove it. */
@Composable
private fun BookmarkMenu(onRename: () -> Unit, onRemove: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(
                KendaiIcons.More,
                contentDescription = stringResource(R.string.reader_bookmark_more),
            )
        }
        Menu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.reader_bookmark_rename)) },
                onClick = {
                    open = false
                    onRename()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.reader_bookmark_remove)) },
                onClick = {
                    open = false
                    onRemove()
                },
            )
        }
    }
}

/** A bookmark being named, from its [name]: Done or Save keeps what's typed, Cancel doesn't. */
@Composable
private fun Renaming(
    name: String,
    onSave: (String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val typed = rememberTextFieldState(name)
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    val label = stringResource(R.string.reader_bookmark_name)
    Column(
        modifier = modifier.fillMaxWidth().ruleUnder().padding(top = 12.dp, end = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        BasicTextField(
            state = typed,
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions =
                KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done,
                ),
            onKeyboardAction = { onSave(typed.text.toString()) },
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            modifier =
                Modifier.fillMaxWidth()
                    .focusRequester(focus)
                    .border(Washi.ruleWidth, colors.primary, WashiCorners.Button)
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
        Row(Modifier.align(Alignment.End)) {
            LinkButton(text = stringResource(R.string.cancel), onClick = onCancel)
            LinkButton(
                text = stringResource(R.string.save),
                onClick = { onSave(typed.text.toString()) },
            )
        }
    }
}

/**
 * The first words on a bookmark's page, in the book's own face, as the highlights are, running the
 * way they do in the book, whichever way the app does.
 */
private val EXCERPT =
    TextStyle(
        fontFamily = Literata,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        textDirection = TextDirection.Content,
    )

/**
 * The first words on a page, as many as fit in [most] letters, ending at a word, with an ellipsis
 * if there were more.
 */
internal fun excerptOf(words: String, most: Int = EXCERPT_LETTERS): String {
    val text = words.replace(SPACES, " ").trim()
    if (text.length <= most) return text
    val cut = text.lastIndexOf(' ', startIndex = most).takeIf { it > most / 2 } ?: most
    return text.take(cut).trimEnd(' ', ',', ';', ':') + "…"
}

private val SPACES = Regex("""\s+""")

/** About how many letters of a page a bookmark keeps, to be known by. */
internal const val EXCERPT_LETTERS = 140
