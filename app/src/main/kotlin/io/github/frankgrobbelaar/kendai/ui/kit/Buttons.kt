package io.github.frankgrobbelaar.kendai.ui.kit

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners

/**
 * The one thing to do on a screen: paper on ink, 48 dp tall. In e-ink, where there's no grey, one
 * that can't be used yet is ink on paper inside a dotted rule, as on the E-ink library board.
 */
@Composable
fun InkButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val dotted = Washi.eink && !enabled
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier =
            modifier
                .heightIn(min = 48.dp)
                .then(if (dotted) Modifier.dotted(Washi.ruleWidth, colors.outline) else Modifier),
        shape = WashiCorners.Button,
        colors =
            ButtonDefaults.buttonColors(
                containerColor = colors.onSurface,
                contentColor = colors.surface,
                disabledContainerColor = if (dotted) colors.surface else colors.outlineVariant,
                disabledContentColor = if (dotted) colors.onSurface else colors.onSurfaceVariant,
            ),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge.copy(fontSize = 16.sp))
    }
}

/** The one thing to do when it can't be undone, such as Remove: white on the seal. */
@Composable
fun SealButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        shape = WashiCorners.Button,
        contentPadding = PaddingValues(horizontal = 22.dp),
        colors =
            ButtonDefaults.buttonColors(
                containerColor = colors.primary,
                contentColor = colors.onPrimary,
            ),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

/**
 * Something to do that isn't the main thing: ink on paper inside a rule, after an [icon] if it has
 * one, as Add a folder has its plus.
 */
@Composable
fun RuleButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp),
        shape = WashiCorners.Button,
        border = BorderStroke(Washi.ruleWidth, colors.outlineVariant),
        colors =
            ButtonDefaults.outlinedButtonColors(
                containerColor = Color.Transparent,
                contentColor = colors.onSurface,
            ),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge.copy(fontSize = 16.sp))
    }
}

/**
 * A quiet action in the seal's colour, like a link: Remove, or with an [icon], Add another folder,
 * which lines its icon up with the list above it. TalkBack says [description] in place of [text]
 * when the text alone wouldn't say what it acts on, as with "Remove Books".
 */
@Composable
fun LinkButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    description: String? = null,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    TextButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 44.dp),
        enabled = enabled,
        shape = WashiCorners.Button,
        contentPadding = PaddingValues(start = if (icon == null) 12.dp else 0.dp, end = 12.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = color),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                modifier =
                    if (description == null) Modifier
                    else Modifier.semantics { contentDescription = description },
            )
        }
    }
}

/** A dotted rule [width] wide just inside a button's edge, round its corners. */
private fun Modifier.dotted(width: Dp, color: Color): Modifier = drawWithContent {
    drawContent()
    val stroke = width.toPx()
    inset(stroke / 2) {
        val outline = WashiCorners.Button.createOutline(size, layoutDirection, this)
        // Dots as wide as the rule, a dot's width apart, as a browser draws a dotted border.
        val dots = PathEffect.dashPathEffect(floatArrayOf(0f, stroke * 2))
        drawOutline(
            outline,
            color,
            style = Stroke(stroke, cap = StrokeCap.Round, pathEffect = dots),
        )
    }
}
