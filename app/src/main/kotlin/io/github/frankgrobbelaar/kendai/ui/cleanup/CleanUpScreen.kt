package io.github.frankgrobbelaar.kendai.ui.cleanup

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.cleanup.CoverSource
import io.github.frankgrobbelaar.kendai.cleanup.Fixes
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.recognition.Language
import io.github.frankgrobbelaar.kendai.recognition.LanguageState
import io.github.frankgrobbelaar.kendai.ui.details.CoverThumbnail
import io.github.frankgrobbelaar.kendai.ui.details.DetailsActions
import io.github.frankgrobbelaar.kendai.ui.details.DetailsForm
import io.github.frankgrobbelaar.kendai.ui.details.DetailsFormState
import io.github.frankgrobbelaar.kendai.ui.jobs.JobWords
import io.github.frankgrobbelaar.kendai.ui.kit.InkButton
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiDialog
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.Overline
import io.github.frankgrobbelaar.kendai.ui.kit.ruleAbove
import io.github.frankgrobbelaar.kendai.ui.kit.ruleUnder
import io.github.frankgrobbelaar.kendai.ui.library.rememberAskToNotify
import io.github.frankgrobbelaar.kendai.ui.library.sizeLabel
import io.github.frankgrobbelaar.kendai.ui.settings.LinkSetting
import io.github.frankgrobbelaar.kendai.ui.settings.SwitchSetting
import io.github.frankgrobbelaar.kendai.ui.settings.languagesValue

/**
 * Clean up for [book], as on the design's Clean up boards, until its job starts, when it closes.
 * Back goes back a step, then [onClose]s.
 */
@Composable
internal fun CleanUpRoute(
    book: CleanUpBook,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    copy: String? = null,
    viewModel: CleanUpViewModel = viewModel(factory = CleanUpViewModel.factory(book, copy)),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val closing by rememberUpdatedState(onClose)
    LaunchedEffect(state.started) { if (state.started) closing() }
    BackHandler(enabled = state.step != CleanUpStep.Fixes, onBack = viewModel::back)
    val notifying = rememberAskToNotify()
    val picker =
        rememberLauncherForActivityResult(PickVisualMedia()) { picked ->
            picked?.let { viewModel.pickCover(it.toString()) }
        }
    val actions =
        remember(viewModel, notifying, picker) {
            CleanUpActions(
                setFixes = viewModel::setFixes,
                showPages = viewModel::showPages,
                showPreview = viewModel::showPreview,
                back = viewModel::back,
                toggle = viewModel::toggle,
                turn = viewModel::turnChosen,
                move = viewModel::moveChosen,
                remove = viewModel::removeChosen,
                putBack = viewModel::putBackChosen,
                preview = viewModel::preview,
                start = {
                    // A job says how it's going in a notification, which Android asks about.
                    notifying()
                    viewModel.start()
                },
                thumbnail = viewModel::thumbnail,
                recognise = viewModel::recognise,
                downloadLanguage = viewModel::downloadLanguage,
                dismissLanguage = viewModel::dismissLanguage,
                leaveOutLanguages = viewModel::leaveOutLanguages,
                details =
                    DetailsActions(
                        type = viewModel::typeDetails,
                        // A comic's cover is one of its pages; an EPUB's or an FB2's, a picture.
                        changeCover = {
                            val from = viewModel.state.value.details?.offer?.cover
                            if (from == CoverSource.Picture) {
                                picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
                            } else {
                                viewModel.showCover()
                            }
                        },
                        keepCover = viewModel::keepCover,
                        coverOf = viewModel::coverOf,
                    ),
                chooseCover = viewModel::chooseCover,
            )
        }
    CleanUpScreen(state = state, actions = actions, onClose = onClose, modifier = modifier)
}

/** Clean up at the step it's at: the fixes, the pages, a comic's cover, or the preview. */
@Composable
internal fun CleanUpScreen(
    state: CleanUpUiState,
    actions: CleanUpActions,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (state.step) {
        CleanUpStep.Fixes -> FixesStep(state, actions, onClose, modifier)
        CleanUpStep.Pages -> PagesStep(state, actions, modifier)
        CleanUpStep.Cover -> CoverStep(state, actions, modifier)
        CleanUpStep.Preview -> PreviewStep(state, actions, modifier)
    }
}

/**
 * Choosing the fixes, as on the design's Choose the fixes board: the book, each fix a switch, the
 * pages to turn, move or remove, Recognise text and Shrink, under Text and size, then the book's
 * details, and on to the preview. An EPUB or an FB2, or a book Fix the details opened, has only its
 * details, and starts from here, as does one whose details are all that change. The foot stays
 * above the keyboard, so its button is never under it.
 */
@Composable
private fun FixesStep(
    state: CleanUpUiState,
    actions: CleanUpActions,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().imePadding()) {
        KendaiTopBar(
            title =
                stringResource(
                    if (state.detailsOnly) R.string.clean_up_fix_details
                    else R.string.clean_up_title
                ),
            subtitle = if (state.detailsOnly) null else stringResource(R.string.clean_up_choose),
            onBack = onClose,
            backIcon = KendaiIcons.Close,
            backDescription = stringResource(R.string.clean_up_close),
        )
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            BookLine(state, actions, Modifier.padding(horizontal = 20.dp))
            val failure = state.failure
            if (failure != null) {
                val why = stringResource(JobWords.failureWords(failure))
                Text(
                    text =
                        stringResource(
                            R.string.clean_up_cant_open,
                            why.replaceFirstChar { it.lowercase() },
                        ),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(20.dp),
                )
            } else {
                if (!state.detailsOnly) {
                    FixSwitches(state, actions.setFixes)
                    LinkSetting(
                        label = stringResource(R.string.clean_up_arrange),
                        value = keptLabel(state),
                        onClick = actions.showPages,
                    )
                    SizeSwitches(state, actions)
                }
                state.details?.let { DetailsSection(it, actions.details) }
            }
        }
        val recognition = state.recognition
        val offers = recognition.offers
        if (recognition.asking && offers != null) {
            DownloadLanguage(offers, actions.downloadLanguage, actions.dismissLanguage)
        }
        FixesFooter(state, actions)
    }
}

/**
 * The foot of the fixes: on to the preview, once the book's open and its details, if they're there,
 * can be written; or, if all the job does is write the details, writing them, once one's changed.
 */
@Composable
private fun FixesFooter(
    state: CleanUpUiState,
    actions: CleanUpActions,
    modifier: Modifier = Modifier,
) {
    if (state.writesDetailsOnly) {
        Footer(
            note = stringResource(R.string.clean_up_nothing_changes),
            action = stringResource(R.string.clean_up_write_details),
            enabled = state.detailsReady,
            onClick = actions.start,
            modifier = modifier,
        )
    } else {
        Footer(
            note = stringResource(R.string.clean_up_nothing_changes),
            action = stringResource(R.string.clean_up_preview),
            enabled = state.open && state.shown > 0 && state.detailsValid,
            onClick = actions.showPreview,
            modifier = modifier,
        )
    }
}

/** The book's details, under Details: its title, author, series and cover, as its format has. */
@Composable
private fun DetailsSection(
    form: DetailsFormState,
    actions: DetailsActions,
    modifier: Modifier = Modifier,
) =
    Column(modifier) {
        Overline(
            text = stringResource(R.string.clean_up_details_heading),
            modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 8.dp),
        )
        DetailsForm(form, actions, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 16.dp))
    }

/** A switch for each fix, under Pages, and what drawing a PDF's pages again does to its text. */
@Composable
private fun FixSwitches(
    state: CleanUpUiState,
    onFixes: (Fixes) -> Unit,
    modifier: Modifier = Modifier,
) =
    Column(modifier) {
        val fixes = state.fixes
        Overline(
            text = stringResource(R.string.clean_up_pages_heading),
            modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 2.dp),
        )
        val switches =
            listOf(
                R.string.fix_straighten to fixes.straighten,
                R.string.fix_crop to fixes.crop,
                R.string.fix_whiten to fixes.whiten,
                R.string.fix_sharpen to fixes.sharpen,
                R.string.fix_black_and_white to fixes.blackAndWhite,
                R.string.fix_drop_blank to fixes.dropBlank,
                R.string.fix_split to fixes.split,
            )
        switches.forEach { (label, on) ->
            SwitchSetting(
                label = stringResource(label),
                checked = on,
                onChange = { onFixes(fixes.with(label, it)) },
                // Which half comes first, so a book read the other way can be told.
                body =
                    when {
                        label != R.string.fix_split || !on -> null
                        state.rightToLeft -> stringResource(R.string.clean_up_right_first)
                        else -> stringResource(R.string.clean_up_left_first)
                    },
            )
        }
        if (state.hasText && fixes.redraws) Note(stringResource(R.string.clean_up_pictures))
        if (state.protectedFromChanges) Note(stringResource(R.string.clean_up_unprotected))
    }

/**
 * The switches under Text and size, as the board has them: Recognise text, for a scan, saying the
 * languages it reads, which can be chosen once there's more than one, and Shrink.
 */
@Composable
private fun SizeSwitches(
    state: CleanUpUiState,
    actions: CleanUpActions,
    modifier: Modifier = Modifier,
) =
    Column(modifier) {
        val fixes = state.fixes
        Overline(
            text = stringResource(R.string.clean_up_size_heading),
            modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 2.dp),
        )
        if (state.recognisable) {
            SwitchSetting(
                label = stringResource(R.string.fix_recognise),
                checked = fixes.recognise,
                onChange = actions.recognise,
                body = recognitionBody(state.recognition),
            )
            if (fixes.recognise && state.recognition.installed.size > 1) {
                RecognitionLanguages(state.recognition, actions.leaveOutLanguages)
            }
        }
        SwitchSetting(
            label = stringResource(R.string.fix_shrink),
            checked = fixes.shrink,
            onChange = { actions.setFixes(fixes.copy(shrink = it)) },
            body = stringResource(R.string.fix_shrink_body),
        )
    }

/**
 * "English · makes the text searchable", or, with no language, how the one offered is getting on:
 * "Downloading English · 45%".
 */
@Composable
private fun recognitionBody(recognition: Recognition): String {
    val language = recognition.offers
    val stands = recognition.stands
    return when {
        recognition.ready ->
            stringResource(
                R.string.fix_recognise_body,
                languagesValue(recognition.reads.map { it.name }),
            )
        language == null -> stringResource(R.string.fix_recognise_none)
        stands is LanguageState.Downloading ->
            stringResource(
                R.string.fix_recognise_downloading,
                language.name,
                (stands.bytesDone * PERCENT / language.size).toInt(),
            )
        stands == LanguageState.Failed || recognition.lost ->
            stringResource(R.string.fix_recognise_failed, language.name)
        else -> stringResource(R.string.fix_recognise_none)
    }
}

/**
 * Asks to download [language], saying how big it is and where it's from, for Recognise text, which
 * has none to read text in.
 */
@Composable
private fun DownloadLanguage(
    language: Language,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) =
    KendaiDialog(
        title = stringResource(R.string.clean_up_language_title, language.name),
        onDismiss = onCancel,
        icon = KendaiIcons.Download,
        modifier = modifier,
        buttons = {
            LinkButton(text = stringResource(R.string.cancel), onClick = onCancel)
            InkButton(text = stringResource(R.string.languages_download), onClick = onDownload)
        },
    ) {
        Text(
            text =
                stringResource(
                    R.string.clean_up_language_body,
                    language.name,
                    sizeLabel(language.size),
                ),
            style = MaterialTheme.typography.bodyMedium,
        )
    }

/** Something the fixes chosen do that the reader should know before they start. */
@Composable
private fun Note(text: String, modifier: Modifier = Modifier) =
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(horizontal = 20.dp, vertical = 4.dp),
    )

/** These fixes, with the one whose switch is called [label] turned [on] or off. */
private fun Fixes.with(label: Int, on: Boolean): Fixes =
    when (label) {
        R.string.fix_straighten -> copy(straighten = on)
        R.string.fix_crop -> copy(crop = on)
        R.string.fix_whiten -> copy(whiten = on)
        R.string.fix_sharpen -> copy(sharpen = on)
        R.string.fix_black_and_white -> copy(blackAndWhite = on)
        R.string.fix_drop_blank -> copy(dropBlank = on)
        else -> copy(split = on)
    }

/** "All 64", or "62 of 64": the pages kept. */
@Composable
private fun keptLabel(state: CleanUpUiState): String? =
    when {
        !state.open -> null
        state.kept == state.count ->
            pluralStringResource(R.plurals.clean_up_all_pages, state.count, state.count)
        else -> stringResource(R.string.clean_up_some_pages, state.kept, state.count)
    }

/**
 * The book: its first page as its cover, or an EPUB's or an FB2's own cover; its title; and
 * "Scanned PDF · 64 pages · 18 MB · Download", or "PDF · 412 KB · Books" if only its details
 * change.
 */
@Composable
private fun BookLine(
    state: CleanUpUiState,
    actions: CleanUpActions,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val cover by
        produceState<ImageBitmap?>(null, state.open, state.pageless, actions) {
            value =
                when {
                    state.pageless -> actions.details.coverOf(null)
                    state.open -> actions.thumbnail(0)
                    else -> null
                }
        }
    Row(
        modifier =
            modifier.fillMaxWidth().heightIn(min = 70.dp).ruleUnder().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CoverThumbnail(cover)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = state.title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = metaOf(state),
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * "Scanned PDF · 64 pages · 18 MB · Download", once the book's open, or "EPUB · 412 KB · Books" for
 * one whose details are all Clean up changes.
 */
@Composable
private fun metaOf(state: CleanUpUiState): String {
    if (state.failure != null) return state.format?.label.orEmpty()
    if (state.detailsOnly && state.details != null) {
        return listOf(state.format?.label.orEmpty(), sizeLabel(state.size), state.folder)
            .filter { it.isNotEmpty() }
            .joinToString(" · ")
    }
    if (!state.open) return stringResource(R.string.clean_up_opening)
    val kind =
        when {
            state.format == BookFormat.Pdf && !state.hasText ->
                stringResource(R.string.clean_up_scanned_pdf)
            else -> state.format?.label.orEmpty()
        }
    val pages = pluralStringResource(R.plurals.save_pages, state.count, state.count)
    return listOf(kind, pages, sizeLabel(state.size), state.folder)
        .filter { it.isNotEmpty() }
        .joinToString(" · ")
}

/** The foot of a step: a [note], and the one thing to do there, its [action]. */
@Composable
internal fun Footer(
    note: String,
    action: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .ruleAbove()
                .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = note,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        InkButton(
            text = action,
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private const val PERCENT = 100
