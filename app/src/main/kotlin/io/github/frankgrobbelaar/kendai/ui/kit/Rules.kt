package io.github.frankgrobbelaar.kendai.ui.kit

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import io.github.frankgrobbelaar.kendai.ui.theme.Washi

/** A hairline along the foot of a row of a list, in the rule's colour. */
@Composable
fun Modifier.ruleUnder(): Modifier {
    val rule = MaterialTheme.colorScheme.outlineVariant
    val width = Washi.ruleWidth
    return drawBehind {
        val y = size.height - width.toPx() / 2
        drawLine(rule, Offset(0f, y), Offset(size.width, y), width.toPx())
    }
}

/** A hairline along the top, in the rule's colour, setting what's under it apart. */
@Composable
fun Modifier.ruleAbove(): Modifier {
    val rule = MaterialTheme.colorScheme.outlineVariant
    val width = Washi.ruleWidth
    return drawBehind {
        val y = width.toPx() / 2
        drawLine(rule, Offset(0f, y), Offset(size.width, y), width.toPx())
    }
}
