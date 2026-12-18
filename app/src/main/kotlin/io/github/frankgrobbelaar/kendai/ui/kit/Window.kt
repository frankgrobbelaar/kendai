package io.github.frankgrobbelaar.kendai.ui.kit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp

/**
 * Whether kendai's window is [width] wide or more. The layout is chosen by the window, not by the
 * room a screen is given in it, so that the rail, Home's columns and the reader's panel agree; and
 * only crossing [width] composes the caller again, not every step of a window being resized.
 */
@Composable
internal fun windowAtLeast(width: Dp): Boolean {
    val window = LocalWindowInfo.current
    val atLeast by
        remember(window, width) { derivedStateOf { window.containerDpSize.width >= width } }
    return atLeast
}
