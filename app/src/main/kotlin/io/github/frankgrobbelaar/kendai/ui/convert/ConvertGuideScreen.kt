package io.github.frankgrobbelaar.kendai.ui.convert

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.convert.TextEncoding
import io.github.frankgrobbelaar.kendai.ui.cleanup.Footer
import io.github.frankgrobbelaar.kendai.ui.kit.EmptyState
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.kit.Overline
import io.github.frankgrobbelaar.kendai.ui.kit.RadioRow
import io.github.frankgrobbelaar.kendai.ui.library.rememberAskToNotify
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners
import io.github.frankgrobbelaar.kendai.ui.theme.WashiText
import kotlinx.coroutines.delay

@Composable
internal fun ConvertGuideRoute(
    book: ConvertGuide,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    copy: String? = null,
    viewModel: ConvertGuideViewModel =
        viewModel(factory = ConvertGuideViewModel.factory(book, copy)),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val closing by rememberUpdatedState(onClose)
    // Once the job's added, it's in Jobs, and this is done.
    LaunchedEffect(state.started) { if (state.started) closing() }
    val notifying = rememberAskToNotify()
    ConvertGuideScreen(
        state = state,
        onChoose = viewModel::choose,
        onStart = {
            // A job says how it's going in a notification, which Android asks about.
            notifying()
            viewModel.start()
        },
        onClose = onClose,
        modifier = modifier,
    )
}

/**
 * Convert to UTF-8, for a guide written in an older encoding, as the design's Clean up screen is
 * laid out, though no board draws it: a preview of the guide's first lines that encodings read
 * differently, the encodings it could have been written in, likeliest first, and the button that
 * adds the job. A guide that's UTF-8 already, or isn't there, says so instead.
 */
@Composable
fun ConvertGuideScreen(
    state: ConvertGuideUiState,
    onChoose: (TextEncoding) -> Unit,
    onStart: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        KendaiTopBar(
            title = stringResource(R.string.action_convert, UTF_8),
            subtitle = state.title,
            onBack = onClose,
            backIcon = KendaiIcons.Close,
            backDescription = stringResource(R.string.clean_up_close),
        )
        when (val reading = state.reading) {
            GuideReading.Opening -> Opening(Modifier.weight(1f))
            GuideReading.Missing ->
                EmptyState(
                    icon = KendaiIcons.Library,
                    title = stringResource(R.string.reader_guide_missing_title),
                    body = stringResource(R.string.reader_guide_missing_body, state.title),
                )
            GuideReading.Utf8 ->
                EmptyState(
                    icon = KendaiIcons.Library,
                    title = stringResource(R.string.convert_guide_utf8_title),
                    body = stringResource(R.string.convert_guide_utf8_body, state.title),
                )
            is GuideReading.Choosing -> {
                Choices(reading, onChoose, Modifier.weight(1f))
                Footer(
                    note = stringResource(R.string.clean_up_nothing_changes),
                    action = stringResource(R.string.action_convert, UTF_8),
                    enabled = !state.started,
                    onClick = onStart,
                )
            }
        }
    }
}

/** The preview, as the encoding chosen reads the guide, over the encodings to choose from. */
@Composable
private fun Choices(
    reading: GuideReading.Choosing,
    onChoose: (TextEncoding) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.verticalScroll(rememberScrollState())) {
        Overline(
            text = stringResource(R.string.clean_up_preview),
            modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 8.dp),
        )
        // Its lines as the guide reader sets them, scrolled sideways if they're wider.
        Text(
            text = reading.preview.joinToString("\n"),
            style = WashiText.Guide,
            softWrap = false,
            modifier =
                Modifier.padding(horizontal = 20.dp)
                    .fillMaxWidth()
                    .clip(WashiCorners.Tile)
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .horizontalScroll(rememberScrollState())
                    .padding(12.dp),
        )
        Overline(
            text = stringResource(R.string.convert_guide_written_in),
            modifier = Modifier.padding(start = 20.dp, top = 18.dp, bottom = 2.dp),
        )
        Column(Modifier.padding(start = 20.dp, end = 12.dp, bottom = 12.dp).selectableGroup()) {
            for (encoding in reading.encodings) {
                RadioRow(
                    label =
                        stringResource(
                            R.string.convert_guide_encoding,
                            stringResource(languageOf(encoding)),
                            encoding.label,
                        ),
                    selected = encoding == reading.chosen,
                    onClick = { onChoose(encoding) },
                )
            }
        }
    }
}

/**
 * That the guide is being opened, said a moment after it starts, as the guide reader says it, and
 * by a screen reader as it comes: a big guide in ASCII alone is read through to find that out.
 */
@Composable
private fun Opening(modifier: Modifier = Modifier) {
    var waited by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(SHOWN_AFTER_MILLIS)
        waited = true
    }
    Box(modifier.fillMaxSize().padding(horizontal = 40.dp), contentAlignment = Alignment.Center) {
        if (waited) {
            Text(
                text = stringResource(R.string.reader_guide_opening),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

/** What [encoding] was written for: a language, or DOS or Unicode. */
private fun languageOf(encoding: TextEncoding): Int =
    when (encoding) {
        TextEncoding.ShiftJis,
        TextEncoding.EucJp -> R.string.encoding_japanese
        TextEncoding.Dos -> R.string.encoding_dos
        TextEncoding.Windows1252 -> R.string.encoding_western
        TextEncoding.Windows1250 -> R.string.encoding_central
        TextEncoding.Windows1251 -> R.string.encoding_cyrillic
        TextEncoding.Koi8R -> R.string.encoding_russian
        TextEncoding.Gb18030 -> R.string.encoding_simplified_chinese
        TextEncoding.Big5 -> R.string.encoding_traditional_chinese
        TextEncoding.EucKr -> R.string.encoding_korean
        TextEncoding.Utf8,
        TextEncoding.Utf16Le,
        TextEncoding.Utf16Be -> R.string.encoding_unicode
    }

/** How long the guide's opening goes unsaid, so a quick one doesn't flash it. */
private const val SHOWN_AFTER_MILLIS = 300L

/** What a guide is written again in, named as encodings are, the same in every language. */
internal const val UTF_8 = "UTF-8"
