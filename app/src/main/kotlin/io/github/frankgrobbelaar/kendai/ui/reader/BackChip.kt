package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners

/**
 * Back to page [page], where the latest jump started, while there's one to go back to, as on the
 * design's game-guides board: floating over the foot of the page, in the seal, saying where. It
 * fades in and out, or comes and goes at once in [eink].
 */
@Composable
internal fun BackChip(
    page: Int?,
    eink: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(
        targetState = page,
        modifier = modifier,
        transitionSpec = {
            if (eink) EnterTransition.None togetherWith ExitTransition.None
            else fadeIn() togetherWith fadeOut()
        },
        label = "back",
    ) { target ->
        // Each page's chip keeps its own number as it fades away.
        if (target != null) Chip(target, eink, onBack)
    }
}

@Composable
private fun Chip(page: Int, eink: Boolean, onBack: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier =
            Modifier.height(44.dp)
                .shadow(if (eink) 0.dp else 6.dp, WashiCorners.Chip)
                .clip(WashiCorners.Chip)
                .background(colors.background)
                .border(1.dp, colors.primary, WashiCorners.Chip)
                .clickable(role = Role.Button, onClick = onBack)
                .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            KendaiIcons.BackTo,
            contentDescription = null,
            tint = colors.primary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = stringResource(R.string.reader_back_to_page, page),
            color = colors.primary,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}
