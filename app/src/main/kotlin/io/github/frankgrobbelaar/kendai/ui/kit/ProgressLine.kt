package io.github.frankgrobbelaar.kendai.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.ui.theme.Washi

/**
 * How far something has got: a 4 dp line in [fill] as far as [fraction] along a [track]. In e-ink,
 * where both are ink, the track is only outlined, so what's still to go shows as paper.
 */
@Composable
fun ProgressLine(fraction: Float, track: Color, fill: Color, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(2.dp)
    val drawnTrack =
        if (Washi.eink) Modifier.border(1.dp, track, shape) else Modifier.background(track)
    Box(
        modifier.fillMaxWidth().height(4.dp).clip(shape).then(drawnTrack).semantics {
            progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
        }
    ) {
        Box(Modifier.fillMaxWidth(fraction).height(4.dp).clip(shape).background(fill))
    }
}
