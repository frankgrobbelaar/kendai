package io.github.frankgrobbelaar.kendai.ui.details

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.ui.kit.InkButton
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiDialog
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiSheet
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.RadioRow
import io.github.frankgrobbelaar.kendai.ui.kit.Segmented
import io.github.frankgrobbelaar.kendai.ui.kit.ruleUnder
import io.github.frankgrobbelaar.kendai.ui.library.sizeLabel
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners

/**
 * Numbering several books in the series they're given, as on the design's board: a switch, and with
 * it on, the books in the order they're numbered, each with its number and buttons that [move] it
 * up or down.
 */
@Composable
internal fun Numbering(
    form: EditForm,
    type: (EditFields) -> Unit,
    move: (String, Int) -> Unit,
    modifier: Modifier = Modifier,
) =
    Column(modifier) {
        val typed = form.typed
        SwitchRow(
            label = stringResource(R.string.edit_number_them),
            checked = typed.numbered,
            onChange = { type(typed.copy(numbered = it)) },
        )
        if (form.numbered) {
            val ordered = form.ordered
            // As many as there are, up to 500, each drawn as it's shown, in a list of its own
            // inside the form; each row keeps its book as the books move.
            LazyColumn(Modifier.heightIn(max = NUMBERED_HEIGHT)) {
                itemsIndexed(ordered, key = { _, book -> book.fingerprint }) { i, book ->
                    NumberedBook(i, ordered.lastIndex, book, move)
                }
            }
        }
    }

/** As tall as the books numbered get, scrolling past that: about eight of them. */
private val NUMBERED_HEIGHT = 400.dp

/** A book [at] its place in the series, from 0, with buttons that [move] it up or down. */
@Composable
private fun NumberedBook(
    at: Int,
    last: Int,
    book: EditedBook,
    move: (String, Int) -> Unit,
    modifier: Modifier = Modifier,
) =
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "${at + 1}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.Center,
            modifier =
                Modifier.size(22.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(top = 2.dp),
        )
        Text(
            text = book.title,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = { move(book.fingerprint, -1) }, enabled = at > 0) {
            Icon(KendaiIcons.Up, stringResource(R.string.edit_move_up, book.title))
        }
        IconButton(onClick = { move(book.fingerprint, 1) }, enabled = at < last) {
            Icon(KendaiIcons.Dropdown, stringResource(R.string.edit_move_down, book.title))
        }
    }

/**
 * The book's language, as a button that opens a sheet of them: for one book, the language chosen,
 * or its own; for several, what they share, or that each keeps its own.
 */
@Composable
internal fun LanguageChoice(
    form: EditForm,
    languages: List<String>,
    type: (EditFields) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val typed = form.typed
    val own = form.about?.language.orEmpty()
    val shown =
        when {
            typed.language.isNotBlank() -> languageName(typed.language)
            !form.one -> stringResource(R.string.edit_keep)
            own.isNotBlank() -> stringResource(R.string.edit_language_own_named, languageName(own))
            else -> stringResource(R.string.edit_language_own)
        }
    val label = stringResource(R.string.details_language)
    val change = stringResource(R.string.edit_language_change, label, shown)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            Modifier.fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(WashiCorners.Button)
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .border(
                    Washi.ruleWidth,
                    MaterialTheme.colorScheme.outlineVariant,
                    WashiCorners.Button,
                )
                .clickable(role = Role.Button) { open = true }
                .semantics { contentDescription = change }
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = shown,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            Icon(KendaiIcons.Chevron, contentDescription = null)
        }
    }
    if (open) {
        LanguageSheet(
            form = form,
            languages = languages,
            onChoose = {
                open = false
                type(typed.copy(language = it))
            },
            onDismiss = { open = false },
        )
    }
}

/**
 * The languages to choose from, in a sheet: first, for one book, its own, as its file says, or, for
 * several, each keeping its own; then every language, the device's first.
 */
@Composable
private fun LanguageSheet(
    form: EditForm,
    languages: List<String>,
    onChoose: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val typed = form.typed.language
    // One book's own is its file's, with no language edited; several books' is each keeping its
    // language, as they started, which is the one they share, if they share one.
    val own = if (form.one) "" else form.start.language
    val ownChosen = typed == own && (form.one || own.isEmpty())
    KendaiSheet(onDismiss = onDismiss) {
        LazyColumn(
            Modifier.fillMaxWidth()
                .padding(start = 20.dp, end = 12.dp, bottom = 20.dp)
                .selectableGroup()
        ) {
            item(key = "own") {
                RadioRow(
                    label =
                        if (form.one) stringResource(R.string.edit_language_own)
                        else stringResource(R.string.edit_keep),
                    selected = ownChosen,
                    onClick = { onChoose(own) },
                )
            }
            items(languages, key = { it }) { tag ->
                RadioRow(
                    label = languageName(tag),
                    selected = !ownChosen && typed == tag,
                    onClick = { onChoose(tag) },
                )
            }
        }
    }
}

/** The book's kind, one of four side by side; for several books that differ, none chosen yet. */
@Composable
internal fun KindChoice(form: EditForm, type: (EditFields) -> Unit, modifier: Modifier = Modifier) =
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.details_kind),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val kinds = BookKind.entries
        val names = kinds.map { stringResource(kindLabel(it)) }
        Segmented(
            count = kinds.size,
            label = names::get,
            selected = kinds.indexOf(form.typed.kind),
            onSelect = { type(form.typed.copy(kind = kinds[it])) },
        )
    }

/**
 * One book's cover, small, saying which it is, with Change, which offers its pages, if it's a PDF
 * or a comic on the device, or a picture; and Keep the book's own cover, once there's another.
 */
@Composable
internal fun CoverRow(state: EditUiState, actions: EditActions, modifier: Modifier = Modifier) {
    val form = checkNotNull(state.form)
    val pick = form.typed.cover
    val kept = form.books.single().edit?.cover != null
    var choosing by rememberSaveable { mutableStateOf(false) }
    val picture by produceState<ImageBitmap?>(null, pick) { value = actions.coverOf(pick) }
    Column(modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CoverThumbnail(picture)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = stringResource(R.string.details_cover),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = coverNote(pick, kept),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LinkButton(
                text = stringResource(R.string.details_change),
                onClick = {
                    if (form.pagesOffered) choosing = true else actions.choosePicture()
                },
            )
        }
        val other = pick is CoverPick.Page || pick is CoverPick.Picture
        if (other || (pick == CoverPick.Keep && kept)) {
            LinkButton(
                text = stringResource(R.string.details_keep_cover),
                onClick = actions.ownCover,
            )
        }
        state.refused?.let { FormNote(stringResource(refusedNote(it))) }
    }
    if (choosing) CoverChoices(actions, onClose = { choosing = false })
}

/** Which cover [pick] gives the book, one [kept] in kendai or not. */
@Composable
private fun coverNote(pick: CoverPick, kept: Boolean): String =
    when (pick) {
        CoverPick.Keep ->
            stringResource(if (kept) R.string.edit_cover_kept else R.string.details_cover_own)
        CoverPick.Own -> stringResource(R.string.details_cover_own)
        is CoverPick.Page -> stringResource(R.string.details_cover_page, pick.index + 1)
        is CoverPick.Picture -> stringResource(R.string.details_cover_picture)
    }

/** Where a new cover comes from, in a sheet: a page of the book, or a picture. */
@Composable
private fun CoverChoices(actions: EditActions, onClose: () -> Unit) {
    KendaiSheet(onDismiss = onClose) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 20.dp)) {
            SheetChoice(
                label = stringResource(R.string.edit_cover_from_page),
                onClick = {
                    onClose()
                    actions.choosePage()
                },
            )
            SheetChoice(
                label = stringResource(R.string.details_cover_picture),
                onClick = {
                    onClose()
                    actions.choosePicture()
                },
            )
        }
    }
}

/** One choice in a sheet of them, as a row 48 dp tall. */
@Composable
private fun SheetChoice(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) =
    Text(
        text = label,
        style = MaterialTheme.typography.bodyLarge,
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(vertical = 13.dp),
    )

/** What the form says of a picture or page that couldn't be the cover. */
private fun refusedNote(why: PictureProblem): Int =
    when (why) {
        PictureProblem.Unreadable -> R.string.details_unreadable
        PictureProblem.TooBig -> R.string.details_too_big
    }

/**
 * Also writing the details into the files, as on the design's board, saying which formats take them
 * and, when only some of the books' files can, how many.
 */
@Composable
internal fun WriteSwitch(
    form: EditForm,
    writable: Int,
    type: (EditFields) -> Unit,
    modifier: Modifier = Modifier,
) {
    val books = form.books.size
    val note =
        if (writable == books) stringResource(R.string.edit_write_body)
        else pluralStringResource(R.plurals.edit_write_some, books, writable, books)
    SwitchRow(
        label = pluralStringResource(R.plurals.edit_write, books),
        note = note,
        checked = form.typed.write,
        onChange = { type(form.typed.copy(write = it)) },
        modifier = modifier,
    )
}

/**
 * A switch with its [label], and a [note] under it if it has one, the row toggling it, as Settings'
 * switches do.
 */
@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    note: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = label, style = MaterialTheme.typography.bodyLarge)
            if (note != null) {
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors =
                SwitchDefaults.colors(
                    checkedTrackColor = colors.primary,
                    checkedThumbColor = colors.onPrimary,
                    uncheckedTrackColor = colors.surfaceContainerHigh,
                    uncheckedThumbColor = colors.outline,
                    uncheckedBorderColor = colors.outline,
                ),
        )
    }
}

/**
 * Asked once before the details are written into [books]' files, as the design's dialogs ask before
 * changing a file: how many, how much, and where, each book named with its folder.
 */
@Composable
internal fun WriteDialog(books: List<AskedBook>, onWrite: () -> Unit, onCancel: () -> Unit) {
    KendaiDialog(
        title = pluralStringResource(R.plurals.edit_write_title, books.size, books.size),
        onDismiss = onCancel,
        buttons = {
            LinkButton(text = stringResource(R.string.cancel), onClick = onCancel)
            InkButton(text = stringResource(R.string.edit_write_button), onClick = onWrite)
        },
        // Up to 500 books: the list scrolls, and Write and Cancel stay in sight.
        scrolls = true,
    ) {
        Text(
            text = stringResource(R.string.edit_write_where, sizeLabel(books.sumOf { it.size })),
            style = MaterialTheme.typography.bodyMedium,
        )
        LazyColumn(Modifier.weight(1f, fill = false)) {
            items(books, key = { it.path }) { book -> AskedRow(book) }
        }
    }
}

/** A book [WriteDialog] asks about: its title, and its folder. */
@Composable
private fun AskedRow(book: AskedBook, modifier: Modifier = Modifier) =
    Row(
        modifier.fillMaxWidth().ruleUnder().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = book.title,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        Text(
            text =
                book.folders.joinToString(" › ").ifEmpty {
                    stringResource(R.string.folders_add_device)
                },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

/**
 * The book's pages, small, to choose one as its cover, as Clean up's Cover step shows them: each
 * named by its number for TalkBack. Says so if the book can't be opened.
 */
@Composable
internal fun PageChoice(
    pages: PagesChoice,
    thumbnail: suspend (Int) -> ImageBitmap?,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val count = pages.count
    when {
        pages.failed ->
            Box(modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(R.string.edit_pages_failed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        count == null -> Box(modifier.fillMaxSize())
        else ->
            Column(modifier) {
                Text(
                    text = stringResource(R.string.edit_pages_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier =
                        Modifier.semantics { heading() }
                            .padding(start = 20.dp, top = 4.dp, bottom = 8.dp),
                )
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(TILE),
                    modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(count, key = { it }) { page -> PageTile(page, thumbnail, onPick) }
                }
            }
    }
}

/** One page, small, with its number, choosing it as the cover. */
@Composable
private fun PageTile(
    page: Int,
    thumbnail: suspend (Int) -> ImageBitmap?,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val picture by produceState<ImageBitmap?>(null, page, thumbnail) { value = thumbnail(page) }
    val name = stringResource(R.string.details_cover_page, page + 1)
    Column(
        modifier
            .clickable(role = Role.Button) { onPick(page) }
            .semantics(mergeDescendants = true) { contentDescription = name },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier.fillMaxWidth()
                .aspectRatio(PAGE_RATIO)
                .clip(WashiCorners.Cover)
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .border(
                    Washi.ruleWidth,
                    MaterialTheme.colorScheme.outlineVariant,
                    WashiCorners.Cover,
                )
        ) {
            picture?.let {
                Image(
                    bitmap = it,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
        Text(
            text = "${page + 1}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private val TILE = 96.dp

/** A page's shape while it's drawn, as most books' pages are. */
private const val PAGE_RATIO = 2f / 3f
