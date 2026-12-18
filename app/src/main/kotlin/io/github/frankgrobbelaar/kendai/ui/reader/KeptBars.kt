package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.systemBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import androidx.core.app.MultiWindowModeChangedInfo
import androidx.core.app.OnMultiWindowModeChangedProvider
import androidx.core.util.Consumer

/**
 * Android's bars where it keeps them on the screen whatever the reader asks, as it does in a split
 * screen or a window of its own, and the page keeps clear of them. Elsewhere none: Android's bars
 * come and go with the reader's own, over the page, which isn't laid out again as they do.
 */
@Composable
internal fun keptBars(): WindowInsets {
    val activity = LocalActivity.current
    var split by remember(activity) { mutableStateOf(activity?.isInMultiWindowMode == true) }
    // Going into a split screen, or out of it, needn't make the activity anew: Android only does
    // when the window's new size crosses one that kendai has resources for. It says so either way.
    DisposableEffect(activity) {
        val windows = activity as? OnMultiWindowModeChangedProvider
        val listener = Consumer<MultiWindowModeChangedInfo> { split = it.isInMultiWindowMode }
        windows?.addOnMultiWindowModeChangedListener(listener)
        onDispose { windows?.removeOnMultiWindowModeChangedListener(listener) }
    }
    return if (split) WindowInsets.systemBars else NO_BARS
}

/** No bars kept, for a reader that can put Android's away. */
internal val NO_BARS = WindowInsets(0, 0, 0, 0)

/** The room the footer keeps at the foot of the page, over the bars Android [kept]. */
@Composable
internal fun footerRoom(kept: WindowInsets): Dp =
    FOOTER_ROOM + kept.asPaddingValues().calculateBottomPadding()

/**
 * The room kept at the foot of pages that don't move as it changes: the read-aloud bar's
 * [barHeight] while the book is [readAloud], or else the footer's, over the bars Android [kept].
 */
@Composable
internal fun pagesFootRoom(readAloud: Boolean, barHeight: Dp, kept: WindowInsets): Dp {
    val footer = footerRoom(kept)
    // The footer's room stays until the read-aloud bar has said its own, so the pages move once.
    return if (readAloud) maxOf(barHeight, footer) else footer
}
