package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.theme.Washi

/**
 * What a pull to look for books again shows: Material's sign, which follows the finger down and
 * spins while the library looks. In e-ink, where that would smear, a still ring with the
 * start-again arrow shows where Material's comes to rest, from when the pull has gone far enough to
 * let go until the looking's done.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PullIndicator(
    state: PullToRefreshState,
    refreshing: Boolean,
    modifier: Modifier = Modifier,
) {
    if (Washi.eink) {
        val pulled by remember(state) { derivedStateOf { state.distanceFraction >= 1f } }
        if (refreshing || pulled) {
            val colors = MaterialTheme.colorScheme
            Box(
                modifier
                    .padding(top = RESTING)
                    .size(SIZE)
                    .background(colors.surface, CircleShape)
                    .border(Washi.ruleWidth, colors.outline, CircleShape)
                    .semantics {
                        if (refreshing) progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(KendaiIcons.StartAgain, contentDescription = null)
            }
        }
    } else {
        PullToRefreshDefaults.Indicator(
            state = state,
            isRefreshing = refreshing,
            modifier = modifier,
        )
    }
}

/** How far down Material's sign comes to rest: its threshold, less its own size. */
private val RESTING = 40.dp

/** Material's sign's size. */
private val SIZE = 40.dp
