package io.github.frankgrobbelaar.kendai.ui.cleanup

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners
import kotlin.math.roundToInt

/**
 * A page before and after, as on the design's Preview board: the scan on the left of a divider
 * that's dragged across it, and the page cleaned up on its right, as it's saved, with the box the
 * crop keeps outlined, what it cuts away shaded, and where it splits marked. Any page kept can be
 * looked at before the job runs.
 */
@Composable
internal fun PreviewStep(
    state: CleanUpUiState,
    actions: CleanUpActions,
    modifier: Modifier = Modifier,
) {
    val preview = state.preview
    val fixes = state.fixes.count
    Column(modifier.fillMaxSize()) {
        KendaiTopBar(
            title = stringResource(R.string.clean_up_preview),
            subtitle = pluralStringResource(R.plurals.clean_up_fixes, fixes, state.title, fixes),
            onBack = actions.back,
        )
        Column(
            modifier =
                Modifier.weight(1f).fillMaxWidth().padding(start = 30.dp, end = 30.dp, top = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Comparison(preview, Modifier.weight(1f).fillMaxWidth())
            if (preview != null) PageSwitcher(preview, state, actions.preview)
            Text(
                text = stringResource(R.string.clean_up_drag),
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val language = state.recognition.offers
        Footer(
            note =
                when {
                    // It starts once the language Recognise text needs is there.
                    state.waitsForLanguage && language != null ->
                        stringResource(R.string.clean_up_waiting_language, language.name)
                    // Or, if that's lost, without it, as the switch, a step back, says too.
                    state.recognition.lost && language != null ->
                        stringResource(R.string.clean_up_language_lost, language.name)
                    state.looking -> stringResource(R.string.clean_up_looking)
                    else -> stringResource(R.string.clean_up_runs_as_job)
                },
            action = pluralStringResource(R.plurals.clean_up_start, state.made, state.made),
            enabled = state.made > 0 && !state.started && !state.waitsForLanguage,
            onClick = actions.start,
        )
    }
}

/** The page before and after, either side of the divider, as big as fits. */
@Composable
private fun Comparison(preview: PreviewPage?, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val before = preview?.before
    val after = preview?.after
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val aspect = before?.let { it.width.toFloat() / it.height } ?: A4
        val fitsWide = maxWidth / maxHeight < aspect
        val page =
            if (fitsWide) Modifier.fillMaxWidth().aspectRatio(aspect)
            else Modifier.fillMaxHeight().aspectRatio(aspect)
        if (before == null || after == null || preview.failed) {
            Box(
                modifier = page.background(colors.surfaceContainer, WashiCorners.Cover),
                contentAlignment = Alignment.Center,
            ) {
                if (preview?.failed == true) {
                    Text(
                        text = stringResource(R.string.clean_up_cant_draw),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(20.dp),
                    )
                }
            }
        } else {
            Divided(preview, page)
        }
    }
}

/** [preview]'s page, drawn before and after either side of a divider that's dragged across it. */
@Composable
private fun Divided(preview: PreviewPage, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val before = checkNotNull(preview.before)
    val after = checkNotNull(preview.after)
    var divider by rememberSaveable { mutableFloatStateOf(HALF) }
    val description = stringResource(R.string.clean_up_page_picture, preview.page + 1)
    // E-ink has no shadows, which it can only draw grey.
    val lift = if (Washi.eink) 0.dp else 6.dp
    BoxWithConstraints(
        modifier.shadow(lift, WashiCorners.Cover).clipToBounds().pointerInput(Unit) {
            detectHorizontalDragGestures { change, across ->
                change.consume()
                divider = (divider + across / size.width).coerceIn(0f, 1f)
            }
        }
    ) {
        Image(
            bitmap = before,
            contentDescription = description,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize(),
        )
        Image(
            bitmap = after,
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier =
                Modifier.fillMaxSize().drawWithContent {
                    clipRect(left = size.width * divider) { this@drawWithContent.drawContent() }
                },
        )
        Marks(preview, divider, Modifier.fillMaxSize())
        Box(
            Modifier.offset { across(constraints.maxWidth * divider, 1.dp) }
                .width(2.dp)
                .fillMaxHeight()
                .background(colors.onSurface)
        )
        Handle(
            divider = divider,
            onDivider = { divider = it },
            modifier =
                Modifier.align(Alignment.CenterStart).offset {
                    across(constraints.maxWidth * divider, HANDLE / 2)
                },
        )
        Tag(stringResource(R.string.clean_up_before), Modifier.align(Alignment.BottomStart))
        Tag(stringResource(R.string.clean_up_after), Modifier.align(Alignment.BottomEnd))
        if (preview.blank) {
            Tag(stringResource(R.string.clean_up_blank), Modifier.align(Alignment.TopEnd))
        }
    }
}

/** [x] pixels across, less [back], to put something [back] wide either side of the divider. */
private fun Density.across(x: Float, back: Dp) = IntOffset(x.roundToInt() - back.roundToPx(), 0)

/**
 * The divider's handle, a slider to those who can't drag it: it's moved to wherever its [divider]
 * is set, from 0 at the left to 1 at the right.
 */
@Composable
private fun Handle(divider: Float, onDivider: (Float) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val dividing = stringResource(R.string.clean_up_divider)
    Box(
        modifier =
            modifier
                .size(HANDLE)
                .shadow(if (Washi.eink) 0.dp else 4.dp, CircleShape)
                .background(colors.onSurface, CircleShape)
                .semantics {
                    contentDescription = dividing
                    progressBarRangeInfo = ProgressBarRangeInfo(divider, 0f..1f)
                    setProgress { value ->
                        onDivider(value.coerceIn(0f, 1f))
                        true
                    }
                },
        contentAlignment = Alignment.Center,
    ) {
        Icon(KendaiIcons.Drag, contentDescription = null, tint = colors.surface)
    }
}

/**
 * On the page after, right of the [divider]: the boxes the crop keeps, outlined, what it cuts away,
 * shaded, or hatched in e-ink, which has no greys, and the line it's split along.
 */
@Composable
private fun Marks(preview: PreviewPage, divider: Float, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val eink = Washi.eink
    val line = if (eink) colors.onSurface else colors.primary
    Canvas(modifier) {
        clipRect(left = size.width * divider) {
            val keeps =
                preview.keeps.map { keep ->
                    Rect(
                        keep.left * size.width,
                        keep.top * size.height,
                        keep.right * size.width,
                        keep.bottom * size.height,
                    )
                }
            val cut =
                Path().apply {
                    fillType = PathFillType.EvenOdd
                    addRect(Rect(Offset.Zero, size))
                    keeps.forEach(::addRect)
                }
            if (eink) {
                clipPath(cut) { hatch(colors.onSurface) }
            } else {
                drawPath(cut, colors.scrim.copy(alpha = CUT_ALPHA))
            }
            val stroke = 2.dp.toPx()
            for (keep in keeps) {
                drawRect(line, keep.topLeft, keep.size, style = Stroke(stroke))
            }
            preview.gutter?.let { gutter ->
                val x = gutter * size.width
                drawLine(
                    color = line,
                    start = Offset(x, 0f),
                    end = Offset(x, size.height),
                    strokeWidth = 2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(DASH, DASH)),
                )
            }
        }
    }
}

/** Lines sloping across all of it, as a cut-away part is hatched in drawings. */
private fun DrawScope.hatch(color: Color) {
    val step = HATCH.toPx()
    val stroke = 2.dp.toPx()
    var x = -size.height
    while (x < size.width) {
        drawLine(color, Offset(x, size.height), Offset(x + size.height, 0f), strokeWidth = stroke)
        x += step
    }
}

/** A label on the page, ink on paper's opposite. */
@Composable
private fun Tag(text: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = colors.surface,
        modifier =
            modifier
                .padding(10.dp)
                .background(colors.onSurface, WashiCorners.Button)
                .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/** "Page 12 of 64", between the pages before and after it of those kept. */
@Composable
private fun PageSwitcher(
    preview: PreviewPage,
    state: CleanUpUiState,
    onPreview: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Turn(
            icon = KendaiIcons.ChevronBack,
            description = stringResource(R.string.clean_up_previous_page),
            enabled = preview.at > 0,
            onClick = { onPreview(preview.at - 1) },
        )
        Text(
            text = stringResource(R.string.job_page_of, preview.page + 1, state.count),
            style = MaterialTheme.typography.titleSmall,
        )
        Turn(
            icon = KendaiIcons.Chevron,
            description = stringResource(R.string.clean_up_next_page),
            enabled = preview.at < state.shown - 1,
            onClick = { onPreview(preview.at + 1) },
        )
    }
}

/** A 48 dp button with a hairline round it, to the page before or after. */
@Composable
private fun Turn(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier =
            modifier
                .size(HANDLE)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, WashiCorners.Button),
    ) {
        Icon(icon, contentDescription = description)
    }
}

/** The handle's size, and the page buttons', as big as a finger needs. */
private val HANDLE = 48.dp
private const val HALF = 0.5f

/** An A4 page's shape, for the page before it's drawn. */
private const val A4 = 210f / 297f
private const val CUT_ALPHA = 0.6f
private const val DASH = 12f

/** How far apart the lines hatching what the crop cuts away are, in e-ink. */
private val HATCH = 10.dp
