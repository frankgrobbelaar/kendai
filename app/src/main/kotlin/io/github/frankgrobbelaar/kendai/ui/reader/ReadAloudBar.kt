package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.speech.SpeechState
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.Menu
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners
import java.text.NumberFormat

/**
 * The bar under the page while the book is read aloud, as on the design's read-aloud board: the
 * sleep timer and the speed, the previous sentence, play or pause and the next, and the voice,
 * which opens the others to choose from; [compact] in a window on its side, or a short one, where
 * it would take almost half the height. [onHeight] hears how tall it is with the system bars away,
 * as they are while it shows, so the page can make room for it at once rather than in steps as they
 * go; or with those Android [kept] on the screen under it, as in a split screen.
 */
@Composable
internal fun ReadAloudBar(
    speech: SpeechState,
    actions: ReadAloudActions,
    onVoices: () -> Unit,
    onHeight: (Dp) -> Unit,
    compact: Boolean,
    modifier: Modifier = Modifier,
    kept: WindowInsets = NO_BARS,
) {
    val colors = MaterialTheme.colorScheme
    val rule = colors.outlineVariant
    val width = Washi.ruleWidth
    val density = LocalDensity.current
    // All the bar keeps clear at its foot once the system bars are away: a cut-out there, if any,
    // or the bars Android keeps.
    val cutout = WindowInsets.displayCutout.union(kept).getBottom(density)
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(colors.surfaceContainer)
                .drawBehind { drawLine(rule, Offset.Zero, Offset(size.width, 0f), width.toPx()) }
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
                    )
                )
                .onSizeChanged { onHeight(with(density) { (it.height + cutout).toDp() }) }
                .padding(
                    start = 20.dp,
                    end = 20.dp,
                    top = if (compact) 8.dp else 12.dp,
                    bottom = 8.dp,
                ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (compact) {
            CompactControls(speech, actions, onVoices)
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SleepTimer(speech.minutesLeft, actions.sleepIn)
                ReadingSpeed(speech.speed, actions.setSpeed)
            }
            Controls(speech.playing, actions, Modifier.fillMaxWidth())
            VoiceLine(speech, onVoices)
        }
    }
}

/**
 * Whether the read-aloud bar is compact in a window [width] by [height]: one on its side, where the
 * bar would take almost half a phone's height, or a short one, as half a phone's screen in split
 * screen.
 */
internal fun compactBarIn(width: Dp, height: Dp): Boolean = width > height || height < SHORT_WINDOW

/**
 * The bar's controls in a window on its side, or a short one: in one row where it's wide enough,
 * the sleep timer and the speed to one side of the buttons and the voice to the other; otherwise
 * the timer, the speed and the voice over the buttons.
 */
@Composable
private fun CompactControls(speech: SpeechState, actions: ReadAloudActions, onVoices: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= ONE_ROW_FROM) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(COMPACT_SPACING),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TimerAndSpeed(speech, actions, Modifier.weight(1f))
                Controls(speech.playing, actions, spacing = COMPACT_SPACING)
                VoiceLine(speech, onVoices, Modifier.weight(1f), inRow = true)
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(COMPACT_SPACING),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TimerAndSpeed(speech, actions)
                    VoiceLine(speech, onVoices, Modifier.weight(1f), inRow = true)
                }
                Controls(speech.playing, actions, Modifier.fillMaxWidth(), COMPACT_SPACING)
            }
        }
    }
}

/** The sleep timer's chip and the speed's, side by side. */
@Composable
private fun TimerAndSpeed(
    speech: SpeechState,
    actions: ReadAloudActions,
    modifier: Modifier = Modifier,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SleepTimer(speech.minutesLeft, actions.sleepIn)
        ReadingSpeed(speech.speed, actions.setSpeed)
    }
}

/** The sleep timer's chip, "Ends in 20 min" while it's set, and the times to choose from. */
@Composable
private fun SleepTimer(minutesLeft: Int?, onSleep: (Int?) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val described =
        if (minutesLeft == null) stringResource(R.string.read_aloud_sleep)
        else stringResource(R.string.read_aloud_sleep_ends_in, minutesLeft)
    Box(modifier) {
        BarChip(onClick = { open = true }, description = described) {
            Icon(KendaiIcons.Timer, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(
                text =
                    if (minutesLeft == null) stringResource(R.string.read_aloud_sleep)
                    else stringResource(R.string.read_aloud_ends_in, minutesLeft),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Menu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.read_aloud_sleep_off)) },
                onClick = {
                    open = false
                    onSleep(null)
                },
            )
            for (minutes in listOf(15, 30, 45, 60)) {
                DropdownMenuItem(
                    text = {
                        Text(pluralStringResource(R.plurals.read_aloud_sleep_in, minutes, minutes))
                    },
                    onClick = {
                        open = false
                        onSleep(minutes)
                    },
                )
            }
        }
    }
}

/** The speed's chip, "1.0×", and the speeds to choose from. */
@Composable
private fun ReadingSpeed(speed: Double, onSpeed: (Double) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        BarChip(
            onClick = { open = true },
            description = stringResource(R.string.read_aloud_speed_described, speedOf(speed)),
            modifier = Modifier.widthIn(min = 56.dp),
        ) {
            Text(
                text = stringResource(R.string.read_aloud_speed, speedOf(speed)),
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Menu(expanded = open, onDismissRequest = { open = false }) {
            for (each in listOf(0.75, 1.0, 1.25, 1.5, 1.75, 2.0)) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(R.string.read_aloud_speed, speedOf(each)),
                            fontWeight = if (each == speed) FontWeight.Bold else null,
                        )
                    },
                    onClick = {
                        open = false
                        onSpeed(each)
                    },
                )
            }
        }
    }
}

/** A speed as the bar says it: "1.0", "1.25". */
private fun speedOf(speed: Double): String =
    NumberFormat.getNumberInstance()
        .apply {
            minimumFractionDigits = 1
            maximumFractionDigits = 2
        }
        .format(speed)

/** A 44 dp chip in a rule, as the board's sleep timer and speed are, which opens a menu. */
@Composable
private fun BarChip(
    onClick: () -> Unit,
    description: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Row(
        modifier =
            modifier
                .heightIn(min = 44.dp)
                .clip(WashiCorners.Chip)
                .border(
                    Washi.ruleWidth,
                    MaterialTheme.colorScheme.outlineVariant,
                    WashiCorners.Chip,
                )
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description }
                .padding(PaddingValues(horizontal = 12.dp)),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
    }
}

/**
 * The previous sentence, play or pause in a round ink button, and the next sentence, [spacing]
 * apart.
 */
@Composable
private fun Controls(
    playing: Boolean,
    actions: ReadAloudActions,
    modifier: Modifier = Modifier,
    spacing: Dp = 28.dp,
) {
    val colors = MaterialTheme.colorScheme
    val playOrPause =
        stringResource(if (playing) R.string.read_aloud_pause else R.string.read_aloud_play)
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(spacing, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = actions.previous, modifier = Modifier.size(48.dp)) {
            Icon(KendaiIcons.Previous, stringResource(R.string.read_aloud_previous))
        }
        Box(
            modifier =
                Modifier.size(60.dp)
                    .clip(CircleShape)
                    .background(colors.onBackground)
                    .clickable(role = Role.Button, onClick = actions.playOrPause)
                    .semantics { contentDescription = playOrPause },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (playing) KendaiIcons.Pause else KendaiIcons.Resume,
                contentDescription = null,
                tint = colors.background,
            )
        }
        IconButton(onClick = actions.next, modifier = Modifier.size(48.dp)) {
            Icon(KendaiIcons.Next, stringResource(R.string.read_aloud_next))
        }
    }
}

/**
 * The voice reading, "Voice 2 · English (United Kingdom)", which opens the voices to choose;
 * [inRow] at the end of a row with the other controls, in two lines at most.
 */
@Composable
private fun VoiceLine(
    speech: SpeechState,
    onVoices: () -> Unit,
    modifier: Modifier = Modifier,
    inRow: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val name = stringResource(R.string.read_aloud_voice_name, speech.voice.number)
    val locale = speech.voice.locale.displayName
    val described = stringResource(R.string.read_aloud_voice_described, name, locale)
    Text(
        text =
            if (speech.failed) stringResource(R.string.read_aloud_failed)
            else stringResource(R.string.read_aloud_voice, name, locale),
        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
        color = if (speech.failed) colors.primary else colors.onSurfaceVariant,
        textAlign = if (inRow) TextAlign.End else TextAlign.Center,
        overflow = TextOverflow.Ellipsis,
        maxLines = if (inRow) 2 else Int.MAX_VALUE,
        modifier =
            modifier
                .fillMaxWidth()
                .clip(WashiCorners.Button)
                .clickable(role = Role.Button, onClick = onVoices)
                .semantics { contentDescription = described }
                .padding(vertical = 10.dp),
    )
}

/**
 * How wide the compact bar is, inside its margins, from which its controls fit in one row: the
 * timer's and speed's chips to one side of the buttons, with the timer set, as on a phone on its
 * side.
 */
private val ONE_ROW_FROM = 700.dp

/** The room between the compact bar's buttons, and between them and the rest. */
private val COMPACT_SPACING = 20.dp
