package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.ruleUnder
import io.github.frankgrobbelaar.kendai.ui.theme.Literata
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners
import kotlin.math.roundToInt

/**
 * Searching the book, over the page, as the design's reading-tools board draws it, or in the panel
 * [beside] it, in a window wide enough: the words in a field at the top, called [fieldLabel], with
 * the way back, [closeLabel]; how many were found and how far through the book the search has got,
 * with Cancel, and, once it's done, how much it [searched], if that's to be said; and each find
 * shown by [item], in its chapter amid the words around it unless it says otherwise, scrolled as
 * [finds] says. A find goes there; Back returns to the page, beside which the panel follows Back's
 * gesture as it goes. A search of a [guide] says so, as TalkBack reads it, rather than "the book".
 */
@Composable
internal fun <P> SearchPage(
    search: SearchUi<P>,
    actions: SearchActions,
    finds: LazyListState,
    onGo: (FoundRow<P>) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    beside: Boolean = false,
    fieldLabel: String = stringResource(R.string.reader_search_field),
    closeLabel: String = stringResource(R.string.reader_search_close),
    searched: String? = null,
    guide: Boolean = false,
    item: @Composable (found: FoundRow<P>, onGo: () -> Unit) -> Unit = { found, go ->
        FoundItem(found, onGo = go)
    },
) {
    val back = rememberPanelBack(onClose)
    val title = stringResource(R.string.reader_search)
    val colors = MaterialTheme.colorScheme
    Column(
        modifier
            .then(if (beside) Modifier.goingBack(back).sidePanel() else Modifier.fillMaxSize())
            .background(if (beside) colors.surfaceContainer else colors.background)
            // Touches stop here, short of the page under it, which a screen reader doesn't reach
            // either: a pane covers what's under it.
            .pointerInput(Unit) {}
            .semantics { paneTitle = title }
            .windowInsetsPadding(if (beside) panelInsets() else WindowInsets.safeDrawing)
    ) {
        SearchBar(search.words, actions, fieldLabel, closeLabel, onClose = onClose)
        if (search.progress != SearchProgress.NotYet) {
            SearchStatus(search.found.size, search.progress, searched, guide, onStop = actions.stop)
        }
        LazyColumn(
            state = finds,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 16.dp),
        ) {
            items(search.found, key = { it.key }) { found -> item(found) { onGo(found) } }
        }
    }
}

/**
 * Where the list of finds for [words] is scrolled to, which the reader keeps while the search page
 * is closed, so a find after the one gone to is where it was; a new search starts at the top.
 */
@Composable
internal fun rememberFindsScroll(words: String): LazyListState =
    rememberSaveable(words, saver = LazyListState.Saver) { LazyListState() }

/**
 * Back to the book, and the field the words are typed in, which looks for them as the keyboard's
 * Search is pressed. Clearing it clears the search, ready for other words.
 */
@Composable
private fun SearchBar(
    words: String,
    actions: SearchActions,
    fieldLabel: String,
    closeLabel: String,
    onClose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val typed = rememberTextFieldState(words)
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // A new search starts with the keyboard up; one with finds shows them first, until the field
    // is touched or cleared. Either way the field has the keys, so none reach the page under it.
    var keyboardOnFocus by remember { mutableStateOf(words.isEmpty()) }
    LaunchedEffect(focus) { focus.requestFocus() }
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 4.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IconButton(onClick = onClose) {
            Icon(KendaiIcons.Back, contentDescription = closeLabel)
        }
        BasicTextField(
            state = typed,
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions =
                KeyboardOptions(
                    imeAction = ImeAction.Search,
                    showKeyboardOnFocus = keyboardOnFocus,
                ),
            onKeyboardAction = {
                keyboard?.hide()
                actions.find(typed.text.toString())
            },
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            modifier =
                Modifier.weight(1f)
                    .focusRequester(focus)
                    .background(colors.surfaceContainer, WashiCorners.Button)
                    .border(Washi.ruleWidth, colors.primary, WashiCorners.Button)
                    .semantics { contentDescription = fieldLabel },
            decorator = { field ->
                Row(
                    Modifier.heightIn(min = 48.dp).padding(start = 12.dp, end = 1.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) { field() }
                    if (typed.text.isNotEmpty()) {
                        ClearButton {
                            typed.clearText()
                            actions.find("")
                            keyboardOnFocus = true
                            focus.requestFocus()
                            keyboard?.show()
                        }
                    }
                }
            },
        )
    }
}

/** Clears the search, in the field the words are typed in. */
@Composable
private fun ClearButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            KendaiIcons.Close,
            contentDescription = stringResource(R.string.reader_search_clear),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * How many finds there are, and how far through the book the search has got, with Cancel while it's
 * looking and a line under it that fills as it goes; once it's done, how much it [searched], if
 * that's to be said.
 */
@Composable
private fun SearchStatus(
    found: Int,
    progress: SearchProgress,
    searched: String?,
    guide: Boolean,
    onStop: () -> Unit,
) {
    Column {
        SearchCount(
            found,
            progress,
            searched.takeIf { progress == SearchProgress.Done },
            guide,
            onStop,
        )
        if (progress is SearchProgress.Searching) {
            SearchLine(
                done = progress.done,
                label = searchingWords(guide),
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp),
            )
        }
    }
}

/**
 * How many finds there are, and how far through the book the search has got, with Cancel, or how
 * much it [searched]. TalkBack says what the search found once it's over, rather than each find as
 * it comes.
 */
@Composable
private fun SearchCount(
    found: Int,
    progress: SearchProgress,
    searched: String?,
    guide: Boolean,
    onStop: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val count =
        if (found == 0 && progress == SearchProgress.Done) {
            stringResource(R.string.reader_search_none)
        } else {
            pluralStringResource(R.plurals.reader_search_found, found, found)
        }
    val howFar = howFar(progress, guide)
    val said =
        if (progress is SearchProgress.Searching) {
            searchingWords(guide)
        } else {
            listOfNotNull(count, howFar, searched).joinToString(". ")
        }
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier.weight(1f).clearAndSetSemantics {
                contentDescription = said
                liveRegion = LiveRegionMode.Polite
            },
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(count, style = MaterialTheme.typography.labelLarge)
            howFar?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        if (progress is SearchProgress.Searching) {
            LinkButton(text = stringResource(R.string.cancel), onClick = onStop)
        }
        if (searched != null) {
            Text(
                searched,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(end = 12.dp).clearAndSetSemantics {},
            )
        }
    }
}

/** What TalkBack says while a [guide] or a book is searched. */
@Composable
private fun searchingWords(guide: Boolean): String =
    stringResource(
        if (guide) R.string.reader_search_progress_guide else R.string.reader_search_progress
    )

/** How far through the book the search has got, unless it's been through it all. */
@Composable
private fun howFar(progress: SearchProgress, guide: Boolean): String? =
    when (progress) {
        is SearchProgress.Searching ->
            stringResource(R.string.reader_search_searching, percentOf(progress.done))
        is SearchProgress.Stopped ->
            stringResource(R.string.reader_search_stopped, percentOf(progress.done))
        is SearchProgress.Full ->
            stringResource(R.string.reader_search_full, percentOf(progress.done))
        is SearchProgress.Failed ->
            stringResource(
                if (guide) R.string.reader_search_failed_guide else R.string.reader_search_failed,
                percentOf(progress.done),
            )
        SearchProgress.NotYet,
        SearchProgress.Done -> null
    }

/**
 * How far the search has got: a line in the seal [done] of the way along a hairline, which TalkBack
 * reads out with [label].
 */
@Composable
private fun SearchLine(done: Float, label: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier.fillMaxWidth().height(3.dp).semantics {
            contentDescription = label
            progressBarRangeInfo = ProgressBarRangeInfo(done, 0f..1f)
        }
    ) {
        Box(
            Modifier.fillMaxWidth()
                .height(Washi.ruleWidth)
                .align(Alignment.Center)
                .background(colors.outlineVariant)
        )
        Box(Modifier.fillMaxWidth(done).fillMaxHeight().background(colors.primary))
    }
}

/**
 * A find: its chapter and page, over the words around it with the words found marked, in the seal's
 * soft colour, or underlined in e-ink, which has no colours.
 */
@Composable
private fun <P> FoundItem(found: FoundRow<P>, onGo: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val where =
        if (found.chapter != null) {
            stringResource(R.string.reader_chapter_page, found.chapter, found.page)
        } else {
            stringResource(R.string.reader_page_alone, found.page)
        }
    val mark = foundMark()
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .ruleUnder()
                .clickable(role = Role.Button, onClick = onGo)
                .padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = where,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
            color = colors.onSurfaceVariant,
        )
        Text(
            text =
                buildAnnotatedString {
                    append(found.snippet.before)
                    withStyle(mark) { append(found.snippet.words) }
                    append(found.snippet.after)
                },
            style = SNIPPET,
            maxLines = SNIPPET_LINES,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * How found words are marked: on the seal's soft colour, or bold and underlined in e-ink, which has
 * no colours.
 */
@Composable
@ReadOnlyComposable
internal fun foundMark(): SpanStyle =
    if (Washi.eink) {
        SpanStyle(fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline)
    } else {
        SpanStyle(background = MaterialTheme.colorScheme.primaryContainer)
    }

private fun percentOf(done: Float): Int = (done * PERCENT).roundToInt()

private const val PERCENT = 100

/**
 * A find's words, as the design's search board sets them: Literata, with room between the lines.
 */
private val SNIPPET = TextStyle(fontFamily = Literata, fontSize = 15.sp, lineHeight = 22.5.sp)

private const val SNIPPET_LINES = 4
