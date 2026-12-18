package io.github.frankgrobbelaar.kendai.ui.kit

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.ui.theme.Washi

/**
 * Material's dropdown menu, which in e-ink has a rule round it in place of the grey shadow that
 * ghosts.
 */
@Composable
fun Menu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        shadowElevation = if (Washi.eink) 0.dp else MenuDefaults.ShadowElevation,
        border =
            if (Washi.eink) BorderStroke(Washi.ruleWidth, MaterialTheme.colorScheme.outline)
            else null,
        content = content,
    )
}
