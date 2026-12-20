package io.github.frankgrobbelaar.kendai.ui.kit

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners
import kotlin.math.roundToInt

/**
 * A sheet that rises for choices about the screen under it, as the design's sheets do: on the sheet
 * colour, 16 dp corners at the top, and a short handle. In e-ink it's there at once, as e-ink's
 * theme stills Material's motion, and the page around it isn't dimmed in grey, which would ghost: a
 * rule edges it instead, as the E-ink boards edge what's over the page. Back closes it at once
 * there too, rather than shrinking it as the gesture goes, which would ghost as well, and leave the
 * rule where the sheet was.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KendaiSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val eink = Washi.eink
    // Open or closed: it never stops halfway.
    val state =
        rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        )
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier =
            modifier.then(
                if (eink) Modifier.edge(state, Washi.ruleWidth, colors.outline) else Modifier
            ),
        sheetState = state,
        shape = WashiCorners.Sheet,
        containerColor = colors.surfaceContainer,
        scrimColor = if (eink) Color.Transparent else BottomSheetDefaults.ScrimColor,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = !eink),
        dragHandle = {
            Box(
                Modifier.padding(top = 10.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .background(colors.outlineVariant, RoundedCornerShape(2.dp))
            )
        },
        content = {
            if (eink) BackHandler(onBack = onDismiss)
            content()
        },
    )
}

/**
 * A rule [width] wide along the top of the [sheet] and down its sides, round its corners. Not along
 * its foot, which is the screen's edge. [ModalBottomSheet] moves the sheet up into place inside the
 * modifier it's given, so the rule is drawn as far down as the sheet is, to the pixel it's put at.
 */
@OptIn(ExperimentalMaterial3Api::class)
private fun Modifier.edge(sheet: SheetState, width: Dp, color: Color): Modifier = drawWithContent {
    drawContent()
    val stroke = width.toPx()
    translate(top = sheet.requireOffset().roundToInt().toFloat()) {
        clipRect(bottom = size.height - stroke) {
            inset(stroke / 2) {
                val outline = WashiCorners.Sheet.createOutline(size, layoutDirection, this)
                drawOutline(outline, color, style = Stroke(stroke))
            }
        }
    }
}
