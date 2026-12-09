@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Rect
import io.github.frankgrobbelaar.kendai.places.HighlightColour
import kotlinx.coroutines.flow.drop
import org.readium.navigator.common.InputListener
import org.readium.navigator.common.NavigationController
import org.readium.navigator.common.OverflowController
import org.readium.navigator.common.SelectionController
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.util.Url

/**
 * Highlighting on the page: the text selected on it, the taps on it and its marks, and what the
 * note sheet is open for, if anything, [noting]. [clear] clears the text selected on the page.
 */
@Stable
internal class Highlighter(
    val selection: TextSelection,
    val taps: PageTaps,
    private val clear: () -> Unit,
    noting: MutableState<Noting?>,
) {
    var noting by noting

    /** Puts the selection away, from the page and the menu both. */
    fun putAway() {
        selection.done()
        clear()
    }
}

/**
 * Highlighting on the page [controller] shows, as [Highlighter] has it: a tap that isn't a page
 * turn, a link or on a highlight goes to [taps]; one on a highlight opens its note. While text is
 * selected, Back puts it away, rather than leaving the book or going back from a jump; and it's put
 * away as another chapter comes on the screen, so text left selected in one gone from it neither
 * keeps the menu looking nor holds taps.
 */
@Composable
internal fun <C> rememberHighlighter(controller: C?, taps: InputListener): Highlighter
    where C : OverflowController, C : SelectionController<*>, C : NavigationController<*, *> {
    val noting = rememberSaveable(stateSaver = NotingSaver) { mutableStateOf<Noting?>(null) }
    val selection = remember { TextSelection() }
    val pageTaps =
        rememberPageTaps(controller, taps, selection) { noting.value = Noting.Highlighted(it) }
    val highlighter =
        remember(controller, pageTaps, noting) {
            Highlighter(selection, pageTaps, clear = { controller?.clearSelection() }, noting)
        }
    BackPutsSelectionAway(selection, onBack = highlighter::putAway)
    SelectionInChapter(selection) { controller?.location?.href }
    return highlighter
}

/** Back, while text is selected, puts it away by [onBack]. */
@Composable
private fun BackPutsSelectionAway(selection: TextSelection, onBack: () -> Unit) {
    BackHandler(enabled = selection.selecting, onBack = onBack)
}

/** Puts the [selection] away whenever the chapter [shown] on the screen changes. */
@Composable
internal fun SelectionInChapter(selection: TextSelection, shown: () -> Url?) {
    val chapter by rememberUpdatedState(shown)
    LaunchedEffect(selection) { snapshotFlow { chapter() }.drop(1).collect { selection.done() } }
}

/**
 * Highlighting over the page: the menu for text selected on it, whose box on the screen [boxOf]
 * says and which [find] finds, and the note sheet, for the highlights of the book [state] has, made
 * and changed by [actions].
 */
@Composable
internal fun SelectionTools(
    highlighter: Highlighter,
    state: ReaderUiState.Reading,
    actions: HighlightActions,
    boxOf: suspend () -> Rect?,
    find: suspend () -> Selected?,
) {
    SelectionMenu(
        selection = highlighter.selection,
        boxOf = boxOf,
        find = { find()?.let { it.copy(highlight = actions.around(it)) } },
        onHighlight = actions::highlight,
        onNote = { highlighter.noting = notingOf(it) },
        onDone = highlighter::putAway,
    )
    NoteSheetFor(
        noting = highlighter.noting,
        highlights = state.highlights.orEmpty(),
        actions = actions,
        onDismiss = { highlighter.noting = null },
    )
}

/**
 * Highlights the [selected] words in [colour]: words that are a highlight already, or lie within
 * one, give it the colour instead.
 */
internal fun HighlightActions.highlight(selected: Selected, colour: HighlightColour) {
    val highlight = selected.highlight
    when {
        highlight == null -> add(selected, colour, "")
        highlight.colour != colour -> edit(highlight.id, colour, highlight.note)
    }
}

/**
 * What the note sheet opens for, for the [selected] words: the highlight they are, or lie within,
 * if any; or else the words, to be highlighted as the note's saved.
 */
internal fun notingOf(selected: Selected): Noting =
    selected.highlight?.let { Noting.Highlighted(it.id) } ?: Noting.Words(selected)
