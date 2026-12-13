package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.github.frankgrobbelaar.kendai.ui.reader.HighlightActions
import io.github.frankgrobbelaar.kendai.ui.reader.NoteSheetFor
import io.github.frankgrobbelaar.kendai.ui.reader.Noting
import io.github.frankgrobbelaar.kendai.ui.reader.NotingSaver
import io.github.frankgrobbelaar.kendai.ui.reader.SelectionMenu
import io.github.frankgrobbelaar.kendai.ui.reader.highlight
import io.github.frankgrobbelaar.kendai.ui.reader.notingOf

/**
 * Highlighting on a PDF's pages: the words selected on them, and what the note sheet is open for,
 * if anything, [noting].
 */
@Stable
internal class PageHighlighter(val selection: PageSelection, noting: MutableState<Noting?>) {
    var noting by noting

    /** Opens the note of the highlight [id], tapped on its page. */
    fun openNote(id: String) {
        noting = Noting.Highlighted(id)
    }
}

/**
 * Highlighting on a PDF's pages, whose text [texts] reads; a comic has none, so for one that isn't
 * a [pdf], there's none. What the note sheet is open for is kept as the screen turns, and while
 * Android stops kendai in the background.
 */
@Composable
internal fun rememberPageHighlighter(texts: PageTexts, pdf: Boolean): PageHighlighter? {
    val noting = rememberSaveable(stateSaver = NotingSaver) { mutableStateOf<Noting?>(null) }
    val scope = rememberCoroutineScope()
    val selection = remember(texts, scope) { PageSelection(texts, scope) }
    val highlighter = remember(selection, noting) { PageHighlighter(selection, noting) }
    return highlighter.takeIf { pdf }
}

/**
 * Highlighting over a PDF's pages, as in a book: the menu for the words selected on them, and the
 * note sheet, for the highlights of the PDF [state] has, made and changed by [actions]. While words
 * are selected, Back puts them away, rather than leaving the PDF or going back from a jump.
 */
@Composable
internal fun PageHighlighting(
    highlighter: PageHighlighter,
    state: PagesUiState.Reading,
    actions: HighlightActions,
) {
    val selection = highlighter.selection
    SelectionMenu(
        selecting = selection.selecting,
        lookAt = { selection.look() },
        find = { words ->
            val selected = selectedOn(words.page, state.pages, words.text, words.range)
            selected.copy(highlight = actions.around(selected))
        },
        onHighlight = actions::highlight,
        onNote = { highlighter.noting = notingOf(it) },
        onDone = selection::putAway,
    )
    BackHandler(enabled = selection.selecting, onBack = selection::putAway)
    NoteSheetFor(
        noting = highlighter.noting,
        highlights = state.highlights.orEmpty(),
        actions = actions,
        onDismiss = { highlighter.noting = null },
    )
}
