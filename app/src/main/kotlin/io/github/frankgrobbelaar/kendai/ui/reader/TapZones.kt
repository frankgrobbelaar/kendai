package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.TapSides
import io.github.frankgrobbelaar.kendai.ui.kit.SealButton
import io.github.frankgrobbelaar.kendai.ui.kit.dashedRule
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners

/**
 * The reader's [content], with where to tap to turn pages shown over it once the book's being
 * [reading], the first time a book is read in e-ink, clear of the [room] the reader keeps for its
 * bars. The sides are as Settings has them ([sides]), and swap for a book read [rightToLeft]. While
 * they're over the page, TalkBack reads only them, as a tap reaches only them.
 */
@Composable
internal fun TapZonesOnce(
    reading: Boolean,
    modifier: Modifier = Modifier,
    rightToLeft: Boolean = false,
    sides: TapSides = TapSides.Sides,
    room: PaddingValues = PaddingValues(bottom = FOOTER_ROOM),
    viewModel: TapZonesViewModel = viewModel(factory = TapZonesViewModel.Factory),
    content: @Composable () -> Unit,
) {
    val shown by viewModel.shown.collectAsStateWithLifecycle()
    val over = shown && reading
    Box(modifier) {
        Box(if (over) Modifier.clearAndSetSemantics {} else Modifier) { content() }
        if (over) TapZones(rightToLeft, onDone = viewModel::seen, sides = sides, room = room)
    }
}

/**
 * Where to tap to turn pages, over the page, as on the E-ink reader board: the zones for back, the
 * menu and next, as Settings has the [sides], in the readers' own shares of the width and clear of
 * the [room] kept for their bars, and a card saying so, which Got it or Back puts away ([onDone]).
 * With neither side turning, the whole page is the menu's. Until then, taps land here rather than
 * on the page.
 */
@Composable
internal fun TapZones(
    rightToLeft: Boolean,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    sides: TapSides = TapSides.Sides,
    room: PaddingValues = PaddingValues(bottom = FOOTER_ROOM),
) {
    val colors = MaterialTheme.colorScheme
    val title = stringResource(R.string.tap_zones_title)
    BackHandler(onBack = onDone)
    Box(
        modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitEachGesture { awaitFirstDown(requireUnconsumed = false).consume() }
            }
            .semantics {
                paneTitle = title
                // First, before anything of the reader's that's still to be read under it.
                isTraversalGroup = true
                traversalIndex = -1f
            }
            .windowInsetsPadding(WindowInsets.safeDrawing)
            // Clear of the reader's bars, which stay as they were.
            .padding(room)
    ) {
        Zones(sides, rightToLeft)
        Column(
            Modifier.align(Alignment.BottomCenter)
                .padding(start = 24.dp, end = 24.dp, bottom = 28.dp)
                .fillMaxWidth()
                .background(colors.surface, WashiCorners.Tile)
                .border(Washi.ruleWidth, colors.outline, WashiCorners.Tile)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                stringResource(
                    if (sides == TapSides.Neither) R.string.tap_zones_body_menu
                    else R.string.tap_zones_body
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            SealButton(
                stringResource(R.string.tap_zones_done),
                onClick = onDone,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * The zones across the page, as the [sides] are in a book read [rightToLeft] or not: one for each
 * side either side of the menu's, or the menu's alone if neither side turns.
 */
@Composable
private fun Zones(sides: TapSides, rightToLeft: Boolean, modifier: Modifier = Modifier) {
    val left = zoneOf(sides.left, rightToLeft)
    val right = zoneOf(sides.right, rightToLeft)
    // The readers take a tap by where it is on the screen, whatever language the phone is in.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            modifier.fillMaxSize().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (left == null || right == null) {
                Zone(TapZone.Page, Modifier.weight(1f))
            } else {
                Zone(left, Modifier.weight(SIDE_SHARE))
                Zone(TapZone.Menu, Modifier.weight(1 - 2 * SIDE_SHARE))
                Zone(right, Modifier.weight(SIDE_SHARE))
            }
        }
    }
}

/** The zone a side is, if a tap there makes [turn] in a book read [rightToLeft] or not. */
private fun zoneOf(turn: PageTurn?, rightToLeft: Boolean): TapZone? =
    when {
        turn == null -> null
        turn.isForward(rightToLeft) -> TapZone.Next
        else -> TapZone.Back
    }

/** A zone of the page: its name, and what TalkBack says a tap there does. */
private enum class TapZone(@param:StringRes val named: Int, @param:StringRes val said: Int) {
    Back(R.string.tap_zones_back, R.string.tap_zones_back_said),
    Menu(R.string.tap_zones_menu, R.string.tap_zones_menu_said),
    Next(R.string.tap_zones_next, R.string.tap_zones_next_said),
    /** The whole page, where neither side turns. */
    Page(R.string.tap_zones_menu, R.string.tap_zones_page_said),
}

/** A [zone] a tap turns the page in, or brings the menu in, ringed with a dashed rule and named. */
@Composable
private fun Zone(zone: TapZone, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val rule = Washi.ruleWidth
    val said = stringResource(zone.said)
    Box(
        modifier
            .fillMaxHeight()
            .dashedRule(rule, colors.outline, WashiCorners.Tile)
            .clearAndSetSemantics {
                contentDescription = said
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(zone.named),
            style = MaterialTheme.typography.titleSmall,
            modifier =
                Modifier.background(colors.surface, WashiCorners.Button)
                    .border(rule, colors.outline, WashiCorners.Button)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}
