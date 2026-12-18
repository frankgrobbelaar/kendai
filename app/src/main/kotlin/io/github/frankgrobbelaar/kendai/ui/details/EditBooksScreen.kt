package io.github.frankgrobbelaar.kendai.ui.details

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.maxLengthReject
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ui.kit.EmptyState
import io.github.frankgrobbelaar.kendai.ui.kit.InkButton
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.kit.ruleAbove

/**
 * Edit details for the books [key] names, as on the design's Editing three books board. It closes
 * ([onClose]) once what's typed is saved, or by its cross.
 */
@Composable
internal fun EditBooksRoute(
    key: EditBooks,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: EditBooksViewModel = viewModel(factory = EditBooksViewModel.factory(key)),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val closing by rememberUpdatedState(onClose)
    LaunchedEffect(state.saved) { if (state.saved) closing() }
    BackHandler(enabled = state.pages != null, onBack = viewModel::closePages)
    val picker =
        rememberLauncherForActivityResult(PickVisualMedia()) { picked ->
            picked?.let { viewModel.pickPicture(it.toString()) }
        }
    val actions =
        remember(viewModel, picker) {
            EditActions(
                type = viewModel::type,
                move = viewModel::move,
                choosePage = viewModel::choosePage,
                pickPage = viewModel::pickPage,
                closePages = viewModel::closePages,
                choosePicture = {
                    picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
                },
                ownCover = viewModel::ownCover,
                save = viewModel::save,
                write = viewModel::write,
                dontWrite = viewModel::dontWrite,
                thumbnail = viewModel::thumbnail,
                coverOf = viewModel::coverOf,
            )
        }
    EditBooksScreen(state, actions, onClose, modifier)
}

/** What Edit details does as the user fills it in. */
@Immutable
class EditActions(
    /** The fields, as they're typed now. */
    val type: (EditFields) -> Unit,
    /** Moves a book, by its fingerprint, places up or down the order its series numbers it in. */
    val move: (String, Int) -> Unit,
    /** Opens the one book's pages, to choose its cover from. */
    val choosePage: () -> Unit,
    /** Makes a page, from 0, the one book's cover. */
    val pickPage: (Int) -> Unit,
    val closePages: () -> Unit,
    /** Opens the photo picker, for a picture to be the one book's cover. */
    val choosePicture: () -> Unit,
    /** Gives the one book back its own cover. */
    val ownCover: () -> Unit,
    val save: () -> Unit,
    /** Saves, writing into the files asked about. */
    val write: () -> Unit,
    /** Doesn't save after all, back at the form. */
    val dontWrite: () -> Unit,
    /** A page, small; null if it can't be drawn. */
    val thumbnail: suspend (Int) -> ImageBitmap?,
    /** The cover a pick gives the one book, small; null if there's none. */
    val coverOf: suspend (CoverPick) -> ImageBitmap?,
)

/**
 * Edit details: the fields, one book's or what several share, kept in kendai, a switch to write
 * them into the files that can take them too, and Save. Choosing one of a book's pages as its cover
 * takes the screen, and writing into files is asked first.
 */
@Composable
fun EditBooksScreen(
    state: EditUiState,
    actions: EditActions,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val form = state.form
    Column(modifier.fillMaxSize().imePadding()) {
        KendaiTopBar(
            title =
                if (form == null || form.one) stringResource(R.string.action_edit_details)
                else pluralStringResource(R.plurals.edit_books, form.books.size, form.books.size),
            subtitle = form?.let { subtitleOf(it) },
            onBack = onClose,
            backIcon = KendaiIcons.Close,
            backDescription = stringResource(R.string.edit_close),
        )
        val pages = state.pages
        when {
            form == null && state.gone ->
                EmptyState(
                    icon = KendaiIcons.Library,
                    title = stringResource(R.string.details_gone_title),
                    body = stringResource(R.string.details_gone_body),
                )
            form == null -> Unit
            pages != null ->
                PageChoice(pages, actions.thumbnail, actions.pickPage, Modifier.weight(1f))
            else -> {
                Fields(state, actions, Modifier.weight(1f))
                Footer(form, state, actions.save)
            }
        }
    }
    state.asking?.let { books -> WriteDialog(books, actions.write, actions.dontWrite) }
}

/** Under the title: the one book's title, or the first's and how many more. */
@Composable
private fun subtitleOf(form: EditForm): String {
    val books = form.books
    return if (books.size == 1) books.single().title
    else
        pluralStringResource(
            R.plurals.edit_books_names,
            books.size - 1,
            books[0].title,
            books.size - 1,
        )
}

/** The fields, scrolling, with what they keep and where. */
@Composable
private fun Fields(state: EditUiState, actions: EditActions, modifier: Modifier = Modifier) {
    val form = checkNotNull(state.form)
    val typed = form.typed
    val type = actions.type
    val keep = stringResource(R.string.edit_keep).takeUnless { form.one }
    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (form.one) {
            DetailsField(
                label = stringResource(R.string.details_title),
                value = typed.title,
                onValueChange = { type(typed.copy(title = it)) },
            )
        }
        DetailsField(
            label = stringResource(R.string.details_author),
            value = typed.author,
            onValueChange = { type(typed.copy(author = it)) },
            hint = stringResource(R.string.edit_authors_hint),
            placeholder = keep.takeIf { form.start.author.isEmpty() },
        )
        SeriesFields(form, type, keep)
        if (form.numbering) Numbering(form, type, actions.move)
        LanguageChoice(form, state.languages, type)
        KindChoice(form, type)
        if (form.one) {
            // Shown again once the file's description is read, as a field keeps what it shows.
            key(form.about != null) {
                DetailsField(
                    label = stringResource(R.string.details_description),
                    value = typed.description,
                    onValueChange = { type(typed.copy(description = it)) },
                    keyboardOptions = SENTENCES,
                    paragraphs = true,
                )
            }
            CoverRow(state, actions)
        }
        KeptNote(form, type)
    }
}

/**
 * The series, and one book's number in it; for several books, a series they differ in [keep]s each
 * book's until one's typed.
 */
@Composable
private fun SeriesFields(
    form: EditForm,
    type: (EditFields) -> Unit,
    keep: String?,
    modifier: Modifier = Modifier,
) {
    val typed = form.typed
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        DetailsField(
            label = stringResource(R.string.details_series),
            value = typed.series,
            onValueChange = {
                // A series emptied takes its number with it.
                type(typed.copy(series = it, number = if (it.isBlank()) "" else typed.number))
            },
            placeholder = keep.takeIf { form.start.series.isEmpty() },
            modifier = Modifier.weight(1f),
        )
        if (form.one) {
            DetailsField(
                label = stringResource(R.string.details_number),
                value = typed.number,
                onValueChange = { type(typed.copy(number = it)) },
                inputTransformation = InputTransformation.maxLengthReject(MOST_TEXT),
                keyboardOptions = NUMBER,
                modifier = Modifier.width(NUMBER_WIDTH),
            )
        }
    }
}

/** Save, over a hairline, once something's changed, saying so if saving failed. */
@Composable
private fun Footer(
    form: EditForm,
    state: EditUiState,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) =
    Column(
        modifier
            .fillMaxWidth()
            .ruleAbove()
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (state.failed) {
            Text(
                text = stringResource(R.string.edit_save_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        InkButton(
            text = stringResource(R.string.save),
            onClick = onSave,
            enabled = form.changed && !state.saving,
            modifier = Modifier.fillMaxWidth(),
        )
    }

/** Where the details are kept, and, where there are files that can take them, the switch. */
@Composable
private fun KeptNote(form: EditForm, type: (EditFields) -> Unit, modifier: Modifier = Modifier) =
    Column(
        modifier.ruleAbove().padding(top = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FormNote(stringResource(R.string.edit_kept))
        val writable = form.writable.size
        if (writable == 0) {
            FormNote(pluralStringResource(R.plurals.edit_write_none, form.books.size))
        } else {
            WriteSwitch(form, writable, type)
        }
    }

/** A book's number in its series, kept as it's typed, as any format's number can be. */
private val NUMBER = KeyboardOptions(imeAction = ImeAction.Next)

/** A description, in sentences. */
private val SENTENCES = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)

private val NUMBER_WIDTH = 96.dp
