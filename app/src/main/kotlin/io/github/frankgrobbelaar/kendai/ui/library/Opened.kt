package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * What the library has open over its books: Sort and view ([sorting]), the actions sheet for the
 * books chosen ([acting]) and a question ([asking]). The sheet, and the questions about the books
 * chosen, close for good once none are ([noneChosen]).
 *
 * A row's More chooses its book alone for the actions sheet ([actAlone]). Closing the sheet without
 * an action ([dismiss]), or a question it asked ([answer], or [ask] with none), then ends that
 * choosing too ([onEnd]), a moment later, so a question answered acts on the book first. Once
 * nothing More opened is open, choosing is as ever ([forgetAlone]).
 */
@Stable
internal class Opened(
    private val scope: CoroutineScope,
    private val onEnd: () -> Unit,
    sorting: Boolean = false,
    acting: Boolean = false,
    alone: Boolean = false,
    asking: Asking? = null,
) {
    /** Whether Sort and view is open. */
    var sorting by mutableStateOf(sorting)

    /** Whether the actions sheet for the books chosen is open. */
    var acting by mutableStateOf(acting)
        private set

    /** Whether the books chosen are the one book a row's More chose, for what it opened. */
    var alone by mutableStateOf(alone)
        private set

    /** The question asked, if any. */
    var asking by mutableStateOf(asking)
        private set

    /** The selecting bar's More: the actions sheet while books are [chosen], else Sort and view. */
    fun more(chosen: Boolean) {
        if (chosen) acting = true else sorting = true
    }

    /** A row's More: chooses [book] alone, as [choose] does, and opens the actions sheet for it. */
    fun actAlone(book: BookItem, choose: (BookItem) -> Unit) {
        choose(book)
        alone = true
        acting = true
    }

    /** Closes the actions sheet as an action's taken. */
    fun close() {
        acting = false
    }

    /** Closes the actions sheet without an action. */
    fun dismiss() {
        acting = false
        endAlone()
    }

    /** Asks [question], or with null, closes the question asked. */
    fun ask(question: Asking?) {
        if (question == null && asking?.aboutChosen == true) endAlone()
        asking = question
    }

    /** A question the actions sheet asked has closed, answered or not. */
    fun answer() = endAlone()

    /** Nothing More opened is open any longer. */
    fun forgetAlone() {
        alone = false
    }

    /** No books are chosen. */
    fun noneChosen() {
        acting = false
        alone = false
        if (asking?.aboutChosen == true) asking = null
    }

    private fun endAlone() {
        if (alone) scope.launch { onEnd() }
    }
}

/**
 * [Opened], kept in the screen's saved state, so it stays as the screen turns and as kendai's
 * closed behind its back; [onClearSelection] ends a choosing More started.
 */
@Composable
internal fun rememberOpened(onClearSelection: () -> Unit): Opened {
    val scope = rememberCoroutineScope()
    val clear by rememberUpdatedState(onClearSelection)
    val end = { clear() }
    return rememberSaveable(saver = openedSaver(scope, end)) { Opened(scope, end) }
}

private fun openedSaver(scope: CoroutineScope, onEnd: () -> Unit): Saver<Opened, Any> =
    listSaver(
        save = { opened ->
            val asking = with(AskingSaver) { save(opened.asking) }.orEmpty()
            listOf(opened.sorting, opened.acting, opened.alone) + asking
        },
        restore = { saved ->
            val asking = saved.drop(OPENED_FLAGS).map { it as String }
            Opened(
                scope = scope,
                onEnd = onEnd,
                sorting = saved[0] as Boolean,
                acting = saved[1] as Boolean,
                alone = saved[2] as Boolean,
                asking = if (asking.isEmpty()) null else AskingSaver.restore(asking),
            )
        },
    )

/** How many of what [openedSaver] saves are whether each thing's open, before the question. */
private const val OPENED_FLAGS = 3
