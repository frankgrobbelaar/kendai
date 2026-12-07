package io.github.frankgrobbelaar.kendai.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners

/**
 * A sheet that rises for choices about the screen under it, as the design's sheets do: on the sheet
 * colour, 16 dp corners at the top, and a short handle.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KendaiSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
        // Open or closed: it never stops halfway.
        sheetState =
            rememberBottomSheetState(
                initialValue = SheetValue.Hidden,
                enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
            ),
        shape = WashiCorners.Sheet,
        containerColor = colors.surfaceContainer,
        dragHandle = {
            Box(
                Modifier.padding(top = 10.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .background(colors.outlineVariant, RoundedCornerShape(2.dp))
            )
        },
        content = content,
    )
}
