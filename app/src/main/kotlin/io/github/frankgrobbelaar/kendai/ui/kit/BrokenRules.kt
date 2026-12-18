package io.github.frankgrobbelaar.kendai.ui.kit

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.unit.Dp

/**
 * A dotted rule [width] wide just inside [shape]'s edge, as the E-ink boards mark what can't be
 * used yet: dots as wide as the rule, a dot's width apart, as a browser draws a dotted border.
 */
fun Modifier.dottedRule(width: Dp, color: Color, shape: Shape): Modifier =
    brokenRule(width, color, shape, dotted = true)

/** A dashed rule [width] wide just inside [shape]'s edge, its dashes and gaps three rules long. */
fun Modifier.dashedRule(width: Dp, color: Color, shape: Shape): Modifier =
    brokenRule(width, color, shape, dotted = false)

private fun Modifier.brokenRule(width: Dp, color: Color, shape: Shape, dotted: Boolean): Modifier =
    drawWithContent {
        drawContent()
        val stroke = width.toPx()
        val pattern =
            if (dotted) floatArrayOf(0f, stroke * 2) else floatArrayOf(stroke * DASH, stroke * DASH)
        inset(stroke / 2) {
            drawOutline(
                shape.createOutline(size, layoutDirection, this),
                color,
                style =
                    Stroke(
                        stroke,
                        cap = if (dotted) StrokeCap.Round else StrokeCap.Butt,
                        pathEffect = PathEffect.dashPathEffect(pattern),
                    ),
            )
        }
    }

/** How long a dash, and the gap after it, is, in rule widths. */
private const val DASH = 3f
