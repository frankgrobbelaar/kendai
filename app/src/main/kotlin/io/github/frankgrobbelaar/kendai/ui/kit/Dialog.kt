package io.github.frankgrobbelaar.kendai.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners

/**
 * A question to answer before going on, as on the design's dialogs: on the sheet colour, an [icon]
 * in a seal tile if it has one, a Literata [title], what it's about, and its [buttons] at the end,
 * the one that goes on last. It all scrolls as one, if it must; or, for [content] that [scrolls]
 * itself, as a long list does, the title and buttons stay, and the content has the room between. In
 * e-ink it comes and goes at once and leaves the page under it as it is, with a rule round it, as
 * on the E-ink reader board.
 */
@Composable
fun KendaiDialog(
    title: String,
    onDismiss: () -> Unit,
    buttons: @Composable RowScope.() -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    scrolls: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val eink = Washi.eink
    val edge =
        if (eink) Modifier.border(Washi.ruleWidth, colors.outline, WashiCorners.Tile) else Modifier
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        if (eink) StillWindow()
        Column(
            modifier =
                modifier
                    .padding(horizontal = 20.dp, vertical = 24.dp)
                    .fillMaxWidth()
                    .clip(WashiCorners.Tile)
                    .background(colors.surfaceContainer)
                    .then(edge)
                    .then(if (scrolls) Modifier else Modifier.verticalScroll(rememberScrollState()))
                    .padding(start = 22.dp, end = 22.dp, top = 24.dp, bottom = 16.dp)
                    .semantics { paneTitle = title },
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (icon != null) {
                Box(
                    Modifier.size(44.dp)
                        .clip(WashiCorners.Button)
                        .background(colors.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = colors.primary)
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            if (scrolls) {
                Column(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    content = content,
                )
            } else {
                content()
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
                content = buttons,
            )
        }
    }
}

/**
 * The window a dialog is in, kept still in e-ink: Android neither dims the page under it in grey,
 * which would ghost, nor animates it as it comes and goes.
 */
@Composable
private fun StillWindow() {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    SideEffect {
        window.setDimAmount(0f)
        window.setWindowAnimations(android.R.style.Animation)
    }
}
