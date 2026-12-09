@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import org.readium.navigator.common.InputListener
import org.readium.navigator.common.OverflowController
import org.readium.navigator.common.SelectionController
import org.readium.r2.shared.ExperimentalReadiumApi

/**
 * Highlighting on a page: the text selected on it, the taps on it and its marks, and what the note
 * sheet is open for, if anything, [noting]. [clear] puts the selection away.
 */
@Stable
internal class Highlighter(
    val selection: TextSelection,
    val taps: PageTaps,
    val clear: () -> Unit,
    noting: MutableState<Noting?>,
) {
    var noting by noting
}

/**
 * Highlighting on the page [controller] shows, as [Highlighter] has it: a tap that isn't a page
 * turn, a link or on a highlight goes to [taps]; one on a highlight opens its note.
 */
@Composable
internal fun <C> rememberHighlighter(controller: C?, taps: InputListener): Highlighter
    where C : OverflowController, C : SelectionController<*> {
    val noting = rememberSaveable(stateSaver = NotingSaver) { mutableStateOf<Noting?>(null) }
    val selection = remember { TextSelection() }
    val pageTaps =
        rememberPageTaps(controller, taps, selecting = { selection.selecting }) {
            noting.value = Noting.Highlighted(it)
        }
    return remember(controller, pageTaps, noting) {
        Highlighter(selection, pageTaps, clear = { controller?.clearSelection() }, noting)
    }
}

/**
 * Highlighting over the page: the menu for text selected on it, which [find] finds, and the note
 * sheet, for the book's highlights in [state], made and changed by [actions].
 */
@Composable
internal fun BoxScope.SelectionTools(
    highlighter: Highlighter,
    state: ReaderUiState.Reading,
    actions: HighlightActions,
    find: suspend () -> Selected?,
) {
    SelectionMenu(
        selection = highlighter.selection,
        find = find,
        onHighlight = { selected, colour -> actions.add(selected.locator, colour, "") },
        onNote = { highlighter.noting = Noting.Words(it.locator) },
        onDone = highlighter.clear,
    )
    NoteSheetFor(
        noting = highlighter.noting,
        highlights = state.highlights,
        actions = actions,
        onDismiss = { highlighter.noting = null },
    )
}
