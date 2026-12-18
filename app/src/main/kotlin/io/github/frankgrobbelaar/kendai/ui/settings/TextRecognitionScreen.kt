package io.github.frankgrobbelaar.kendai.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.recognition.LanguageState
import io.github.frankgrobbelaar.kendai.ui.kit.InkButton
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiDialog
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.Overline
import io.github.frankgrobbelaar.kendai.ui.kit.ProgressLine
import io.github.frankgrobbelaar.kendai.ui.kit.ruleUnder
import io.github.frankgrobbelaar.kendai.ui.library.sizeLabel
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners

@Composable
fun TextRecognitionRoute(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: TextRecognitionViewModel = viewModel(factory = TextRecognitionViewModel.Factory),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    TextRecognitionScreen(
        state = state,
        actions =
            LanguageActions(
                onDownload = viewModel::download,
                onCancel = viewModel::cancel,
                onRemove = viewModel::remove,
            ),
        onBack = onBack,
        modifier = modifier,
    )
}

/** What can be done with a language, by its code: download it, stop it downloading, remove it. */
@Immutable
class LanguageActions(
    val onDownload: (String) -> Unit,
    val onCancel: (String) -> Unit,
    val onRemove: (String) -> Unit,
)

/**
 * The question before removing the language [removing], which a waiting Clean up needs. It goes
 * once its language isn't installed or no Clean up needs it, rather than waiting to come back
 * unasked, or to say a Clean up waits when none does.
 */
@Composable
private fun RemoveWaiting(
    state: TextRecognitionUiState,
    removing: String?,
    onRemove: (String) -> Unit,
    onDone: () -> Unit,
) {
    val installed = state.installed
    val done by rememberUpdatedState(onDone)
    LaunchedEffect(installed, state.needed) {
        if (
            installed != null &&
                (installed.none { it.language.code == removing } || removing !in state.needed)
        )
            done()
    }
    installed
        ?.firstOrNull { it.language.code == removing }
        ?.let { item ->
            RemoveWaitingDialog(
                language = item.language.name,
                onRemove = {
                    onRemove(item.language.code)
                    onDone()
                },
                onKeep = onDone,
            )
        }
}

/**
 * Settings › Text recognition, as on the design's board 11.4: the languages Clean up recognises
 * text in. Those installed come first, each with Remove, then those available, each with its size
 * and Download, then how far it's got, with Cancel; the first few until More languages. Each is
 * downloaded from Tesseract's repository on GitHub only when asked. Removing one a Clean up still
 * waiting to run needs asks first.
 */
@Composable
fun TextRecognitionScreen(
    state: TextRecognitionUiState,
    actions: LanguageActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var more by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    val asking =
        remember(actions, state.needed) {
            LanguageActions(
                onDownload = actions.onDownload,
                onCancel = actions.onCancel,
                onRemove = { code ->
                    if (code in state.needed) removing = code else actions.onRemove(code)
                },
            )
        }
    RemoveWaiting(
        state = state,
        removing = removing,
        onRemove = actions.onRemove,
        onDone = { removing = null },
    )
    Column(modifier.fillMaxSize()) {
        KendaiTopBar(
            title = stringResource(R.string.settings_text_recognition),
            subtitle = stringResource(R.string.nav_settings),
            onBack = onBack,
        )
        Column(
            Modifier.weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 16.dp)
        ) {
            Text(
                text = stringResource(R.string.languages_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val installed = state.installed
            if (installed != null) {
                LanguageLists(
                    installed = installed,
                    available = if (more) state.available else state.fewer,
                    actions = asking,
                )
                if (!more && state.fewer.size < state.available.size) {
                    LinkButton(
                        text = stringResource(R.string.languages_more),
                        onClick = { more = true },
                        // Its words line up with the languages', rather than its edge.
                        modifier = Modifier.padding(top = 6.dp).offset(x = (-12).dp),
                    )
                }
                SourceNote(Modifier.padding(top = 16.dp))
            }
        }
    }
}

/**
 * Asks before the [language] a Clean up waiting to run needs is removed ([onRemove]), or kept
 * ([onKeep]): that Clean up would stop, with no language to recognise its text in.
 */
@Composable
private fun RemoveWaitingDialog(language: String, onRemove: () -> Unit, onKeep: () -> Unit) {
    KendaiDialog(
        title = stringResource(R.string.languages_remove_title, language),
        onDismiss = onKeep,
        buttons = {
            LinkButton(text = stringResource(R.string.languages_keep), onClick = onKeep)
            InkButton(text = stringResource(R.string.languages_remove), onClick = onRemove)
        },
    ) {
        Text(
            text = stringResource(R.string.languages_remove_waiting, language),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** The languages [installed], then those [available], under their headings. */
@Composable
private fun LanguageLists(
    installed: List<LanguageItem>,
    available: List<LanguageItem>,
    actions: LanguageActions,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        if (installed.isNotEmpty()) {
            Overline(
                stringResource(R.string.languages_installed),
                Modifier.padding(top = 18.dp, bottom = 2.dp),
            )
            installed.forEach { key(it.language.code) { LanguageRow(it, actions) } }
        }
        if (available.isNotEmpty()) {
            Overline(
                stringResource(R.string.languages_available),
                Modifier.padding(top = if (installed.isEmpty()) 18.dp else 22.dp, bottom = 2.dp),
            )
            available.forEach { key(it.language.code) { LanguageRow(it, actions) } }
        }
    }
}

/**
 * A language: its name, then its own name and size, or how far it's got, then what can be done with
 * it.
 */
@Composable
private fun LanguageRow(
    item: LanguageItem,
    actions: LanguageActions,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val language = item.language
    val state = item.state
    Row(
        modifier.fillMaxWidth().heightIn(min = 60.dp).ruleUnder().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = language.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = detailOf(item),
                style = MaterialTheme.typography.bodySmall,
                color =
                    if (state == LanguageState.Failed) colors.primary else colors.onSurfaceVariant,
            )
            if (state is LanguageState.Downloading) {
                ProgressLine(
                    fraction = (state.bytesDone.toFloat() / language.size).coerceIn(0f, 1f),
                    track = colors.outlineVariant,
                    fill = colors.primary,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
        LanguageAction(item, actions)
    }
}

/** What can be done with a language as it stands: Remove, Cancel or Download. */
@Composable
private fun LanguageAction(item: LanguageItem, actions: LanguageActions) {
    val language = item.language
    when (item.state) {
        LanguageState.Installed ->
            LinkButton(
                text = stringResource(R.string.languages_remove),
                onClick = { actions.onRemove(language.code) },
                description = stringResource(R.string.languages_remove_described, language.name),
            )
        is LanguageState.Downloading ->
            RowButton(
                text = stringResource(R.string.cancel),
                onClick = { actions.onCancel(language.code) },
                description = stringResource(R.string.languages_cancel_described, language.name),
            )
        LanguageState.Available,
        LanguageState.Failed ->
            RowButton(
                text = stringResource(R.string.languages_download),
                onClick = { actions.onDownload(language.code) },
                description =
                    stringResource(
                        R.string.languages_download_described,
                        language.name,
                        sizeLabel(language.size),
                    ),
                icon = KendaiIcons.Download,
            )
    }
}

/**
 * The line under a language's name: how big it is, and where it stands. Its own name is tagged with
 * its locale, so it's drawn in its own shapes: Chinese, Japanese and Korean draw some of the same
 * characters differently.
 */
@Composable
private fun detailOf(item: LanguageItem): AnnotatedString {
    val language = item.language
    val size = sizeLabel(language.size)
    val detail =
        when (val state = item.state) {
            LanguageState.Installed -> stringResource(R.string.languages_installed_detail, size)
            is LanguageState.Downloading ->
                stringResource(R.string.languages_downloading, sizeLabel(state.bytesDone), size)
            LanguageState.Failed -> stringResource(R.string.languages_failed)
            LanguageState.Available ->
                if (language.ownName == language.name) size
                else stringResource(R.string.languages_detail, language.ownName, size)
        }
    return buildAnnotatedString {
        append(detail)
        val at = detail.indexOf(language.ownName)
        if (at >= 0) {
            val locale = SpanStyle(localeList = LocaleList(language.tag))
            addStyle(locale, at, at + language.ownName.length)
        }
    }
}

/**
 * A row's button, as Download is on the board: outlined, a little smaller than the rule buttons
 * under lists. TalkBack says [description], which names the language, in place of [text].
 */
@Composable
private fun RowButton(
    text: String,
    onClick: () -> Unit,
    description: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    val colors = MaterialTheme.colorScheme
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 44.dp),
        shape = WashiCorners.Button,
        border = BorderStroke(Washi.ruleWidth, colors.outlineVariant),
        colors =
            ButtonDefaults.outlinedButtonColors(
                containerColor = Color.Transparent,
                contentColor = colors.onSurface,
            ),
        contentPadding = PaddingValues(start = if (icon == null) 14.dp else 10.dp, end = 14.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp),
            modifier = Modifier.semantics { contentDescription = description },
        )
    }
}

/** Where the languages come from, and when. */
@Composable
private fun SourceNote(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .background(colors.surfaceContainer, WashiCorners.Tile)
            .border(Washi.ruleWidth, colors.outlineVariant, WashiCorners.Tile)
            .padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            KendaiIcons.Info,
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier.padding(top = 1.dp).size(20.dp),
        )
        Text(
            text = stringResource(R.string.languages_source),
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
            color = colors.onSurfaceVariant,
        )
    }
}
