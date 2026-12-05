package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.theme.Literata
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners

/** The bar over the page: back, the book and its chapter, the contents and the appearance. */
@Composable
internal fun ReaderTopBar(
    title: String,
    chapter: String?,
    onBack: () -> Unit,
    onContents: () -> Unit,
    onAppearance: () -> Unit,
    modifier: Modifier = Modifier,
) {
    KendaiTopBar(
        title = title,
        subtitle = chapter,
        onBack = onBack,
        modifier =
            modifier
                .background(MaterialTheme.colorScheme.background)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                    )
                ),
    ) {
        IconButton(onClick = onContents) {
            Icon(
                KendaiIcons.Contents,
                contentDescription = stringResource(R.string.reader_contents),
            )
        }
        val appearance = stringResource(R.string.reader_appearance)
        IconButton(onClick = onAppearance) {
            // "Aa", as the design draws it; TalkBack says what it opens.
            Text(
                text = "Aa",
                fontFamily = Literata,
                fontWeight = FontWeight.SemiBold,
                fontSize = 17.sp,
                modifier = Modifier.semantics { contentDescription = appearance },
            )
        }
    }
}

/**
 * The bar under the page, as on the design's Kit · Page bar: how far through the book, which can be
 * dragged to go elsewhere, the page and the time left in the chapter, and the night theme, unless
 * there's no [onNight], as in e-ink, which is black and white whatever the theme.
 */
@Composable
internal fun PageBar(
    whereabouts: Whereabouts,
    night: Boolean,
    onSeek: (Double) -> Unit,
    onNight: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val rule = colors.outlineVariant
    val width = Washi.ruleWidth
    // Where a drag would go, while it's under way.
    var dragging by remember { mutableStateOf<Double?>(null) }
    val shownProgression = dragging ?: whereabouts.progression
    val shownPage = dragging?.let { pageAt(it, whereabouts.pages) } ?: whereabouts.page
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(colors.background)
                .drawBehind { drawLine(rule, Offset.Zero, Offset(size.width, 0f), width.toPx()) }
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
                    )
                )
                .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ProgressRule(
            progression = shownProgression,
            onDrag = { dragging = it },
            onRelease = { progression ->
                dragging = null
                onSeek(progression)
            },
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PageAndTimeLeft(
                shownPage,
                whereabouts.pages,
                whereabouts.minutesLeft,
                Modifier.weight(1f),
            )
            if (onNight != null) {
                IconButton(
                    onClick = onNight,
                    modifier = Modifier.size(44.dp).border(width, rule, WashiCorners.Tile),
                ) {
                    Icon(
                        KendaiIcons.Night,
                        contentDescription =
                            stringResource(
                                if (night) R.string.reader_day else R.string.reader_night
                            ),
                    )
                }
            }
        }
    }
}

/** "Page 214 of 612", and how long the rest of the chapter takes under it. */
@Composable
private fun PageAndTimeLeft(
    page: Int,
    pages: Int,
    minutesLeft: Int,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Text(
            text = stringResource(R.string.reader_page, page, pages),
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
            fontWeight = FontWeight.Bold,
        )
        Text(
            text =
                if (minutesLeft == 0) {
                    stringResource(R.string.reader_last_minute)
                } else {
                    pluralStringResource(R.plurals.reader_minutes_left, minutesLeft, minutesLeft)
                },
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * How far through the book: a hairline with a 3 dp seal rule along it and a knob at its end. A tap
 * or a drag picks somewhere else in the book; letting go goes there.
 */
@Composable
private fun ProgressRule(
    progression: Double,
    onDrag: (Double) -> Unit,
    onRelease: (Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val rule = colors.outlineVariant
    val seal = colors.primary
    val drag by rememberUpdatedState(onDrag)
    val release by rememberUpdatedState(onRelease)
    val description = stringResource(R.string.reader_how_far)
    Box(
        modifier
            .fillMaxWidth()
            .height(24.dp)
            .semantics {
                contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(progression.toFloat(), 0f..1f)
                setProgress { target ->
                    release(target.toDouble())
                    true
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { offset -> release(fractionOf(offset.x, size.width)) }
            }
            .pointerInput(Unit) {
                var last = 0.0
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        last = fractionOf(offset.x, size.width)
                        drag(last)
                    },
                    onDragEnd = { release(last) },
                    onDragCancel = { release(last) },
                ) { change, _ ->
                    last = fractionOf(change.position.x, size.width)
                    drag(last)
                }
            }
            .drawBehind {
                val middle = size.height / 2
                val end = size.width * progression.toFloat()
                drawLine(rule, Offset(0f, middle), Offset(size.width, middle), 1.dp.toPx())
                drawLine(seal, Offset(0f, middle), Offset(end, middle), 3.dp.toPx())
                drawCircle(seal, radius = 6.dp.toPx(), center = Offset(end, middle))
            }
    )
}

/** In scrolling, a thin rail down the side shows how far through the book the page is. */
@Composable
internal fun ScrollRail(progression: Double, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val rule = colors.outlineVariant
    val seal = colors.primary
    Box(
        modifier
            .fillMaxHeight()
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End)
            )
            .padding(vertical = 20.dp)
            .padding(end = 10.dp)
            .width(3.dp)
            .drawBehind {
                val x = size.width / 2
                drawLine(rule, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                drawLine(
                    seal,
                    Offset(x, 0f),
                    Offset(x, size.height * progression.toFloat()),
                    3.dp.toPx(),
                )
            }
    )
}

private fun fractionOf(x: Float, width: Int): Double =
    if (width == 0) 0.0 else (x / width).toDouble().coerceIn(0.0, 1.0)
