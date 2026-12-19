@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.github.frankgrobbelaar.kendai.TapSides
import io.github.frankgrobbelaar.kendai.places.HighlightColour
import org.readium.navigator.common.HyperlinkListener
import org.readium.navigator.common.InputListener
import org.readium.navigator.common.OverflowController
import org.readium.navigator.common.SelectionController
import org.readium.r2.shared.ExperimentalReadiumApi

/**
 * Highlighting on the page: the text selected on it, the taps on it, its marks and links included,
 * and what the note sheet is open for, if anything, [noting]. [putAway] puts the selection away,
 * from the page and the menu both.
 */
@Stable
internal class Highlighter(
    val selection: TextSelection,
    val taps: PageTaps,
    val putAway: () -> Unit,
    noting: MutableState<Noting?>,
) {
    var noting by noting
}

/**
 * Highlighting on the page [controller] shows, as [Highlighter] has it: a tap at a side turns the
 * page as [sides] has it; a tap that isn't a page turn, a link or on a highlight goes to [taps],
 * and a link to [links]; one on a highlight opens its note. While text is selected, a tap only puts
 * it away, and so does Back, rather than leaving the book or going back from a jump. Putting it
 * away clears it from every page Readium has loaded.
 */
@Composable
internal fun <C> rememberHighlighter(
    controller: C?,
    taps: InputListener,
    links: HyperlinkListener,
    sides: TapSides,
): Highlighter where C : OverflowController, C : SelectionController<*> {
    val noting = rememberSaveable(stateSaver = NotingSaver) { mutableStateOf<Noting?>(null) }
    val selection = remember { TextSelection() }
    val page by rememberUpdatedState(controller)
    val putAway: () -> Unit =
        remember(selection) {
            {
                selection.done()
                page?.clearSelection()
            }
        }
    val pageTaps =
        rememberPageTaps(controller, taps, links, selection, onHold = putAway, sides) {
            noting.value = Noting.Highlighted(it)
        }
    val highlighter =
        remember(pageTaps, noting) { Highlighter(selection, pageTaps, putAway, noting) }
    BackPutsSelectionAway(selection, onBack = putAway)
    return highlighter
}

/** Back, while text is selected, puts it away by [onBack]. */
@Composable
private fun BackPutsSelectionAway(selection: TextSelection, onBack: () -> Unit) {
    BackHandler(enabled = selection.selecting, onBack = onBack)
}

/**
 * Highlighting over the page: the menu for text selected on it, which it looks at by [lookAt] and
 * reads by [find], and the note sheet, for the highlights of the book [state] has, made and changed
 * by [actions].
 */
@Composable
internal fun <S> SelectionTools(
    highlighter: Highlighter,
    state: ReaderUiState.Reading,
    actions: HighlightActions,
    lookAt: suspend () -> SelectionLook<S>?,
    find: suspend (S) -> Selected?,
) {
    SelectionMenu(
        selecting = highlighter.selection.selecting,
        lookAt = lookAt,
        find = { what -> find(what)?.let { it.copy(highlight = actions.around(it)) } },
        onHighlight = actions::highlight,
        onNote = { highlighter.noting = notingOf(it) },
        onDone = highlighter.putAway,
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
