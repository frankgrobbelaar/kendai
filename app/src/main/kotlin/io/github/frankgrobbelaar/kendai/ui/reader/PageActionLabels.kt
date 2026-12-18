package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import io.github.frankgrobbelaar.kendai.R

/** What a page's accessibility actions are called. */
internal class PageActionLabels(
    val next: String,
    val previous: String,
    val bars: String,
    val zoom: String,
)

@Composable
internal fun pageActionLabels() =
    PageActionLabels(
        next = stringResource(R.string.reader_action_next_page),
        previous = stringResource(R.string.reader_action_previous_page),
        bars = stringResource(R.string.reader_action_bars),
        zoom = stringResource(R.string.reader_action_zoom),
    )

/**
 * What TalkBack and Switch Access can do on a page in place of the touches that only a finger
 * makes: a tap at a side turns the page and one in the middle shows or hides the bars, and a pinch
 * or double tap zooms, if the page can ([zoom]).
 */
internal fun Modifier.pageActions(
    labels: PageActionLabels,
    turn: (PageTurn) -> Unit,
    toggleBars: () -> Unit,
    zoom: (() -> Unit)? = null,
): Modifier = semantics {
    customActions = buildList {
        add(
            CustomAccessibilityAction(labels.next) {
                turn(PageTurn.Forward)
                true
            }
        )
        add(
            CustomAccessibilityAction(labels.previous) {
                turn(PageTurn.Backward)
                true
            }
        )
        add(
            CustomAccessibilityAction(labels.bars) {
                toggleBars()
                true
            }
        )
        if (zoom != null) {
            add(
                CustomAccessibilityAction(labels.zoom) {
                    zoom()
                    true
                }
            )
        }
    }
}
