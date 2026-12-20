package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import io.github.frankgrobbelaar.kendai.FullRefresh
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull

/**
 * Clears an [eink] screen of what earlier pages leave behind, every so many pages turned as
 * [refresh] says, as Settings › Reading defaults chooses, or never for null, or a screen that isn't
 * e-ink: each [page] shown after the first is a turn, and every so many, a frame of black, then one
 * of white, goes over the whole screen, each for as long as an e-ink screen takes to draw it. An
 * e-ink screen redraws whole for a change as big as that, so no maker's own way of asking for it is
 * needed. Touches and TalkBack pass through.
 */
@Composable
internal fun FullRefreshes(
    eink: Boolean,
    refresh: FullRefresh?,
    page: Any?,
    modifier: Modifier = Modifier,
) {
    val every = refresh?.pages?.takeIf { eink }
    val shown by rememberUpdatedState(page)
    var frame by remember { mutableStateOf<Color?>(null) }
    if (every != null) {
        LaunchedEffect(every) {
            var turns = 0
            snapshotFlow { shown }
                .filterNotNull()
                .drop(1)
                .collect {
                    turns++
                    if (turns % every == 0) {
                        try {
                            frame = Color.Black
                            delay(FRAME_MILLIS)
                            frame = Color.White
                            delay(FRAME_MILLIS)
                        } finally {
                            frame = null
                        }
                    }
                }
        }
    }
    frame?.let { Box(modifier.fillMaxSize().background(it).testTag(FULL_REFRESH)) }
}

/** How long each frame of a full refresh shows: as long as an e-ink screen takes to draw it. */
internal const val FRAME_MILLIS = 200L

/** A full refresh's frame, for tests. */
internal const val FULL_REFRESH = "full refresh"
