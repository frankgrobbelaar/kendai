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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners

/**
 * The way back the [offer] gives, as on the design's game-guides board: floating over the foot of
 * the page, in the seal, saying where. It fades in and out, or comes and goes at once in [eink].
 */
@Composable
internal fun BackChip(
    offer: BackOffer?,
    eink: Boolean,
    onBack: () -> Unit,
    onStartAgain: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(
        targetState = offer,
        modifier = modifier,
        transitionSpec = {
            if (eink) EnterTransition.None togetherWith ExitTransition.None
            else fadeIn() togetherWith fadeOut()
        },
        label = "back",
    ) { target ->
        // Each chip keeps its own words as it fades away.
        when (target) {
            is BackOffer.ToPage ->
                Chip(
                    icon = KendaiIcons.BackTo,
                    text = stringResource(R.string.reader_back_to_page, target.page),
                    eink = eink,
                    onClick = onBack,
                )
            is BackOffer.ToLine ->
                Chip(
                    icon = KendaiIcons.BackTo,
                    text =
                        if (target.section != null) {
                            stringResource(
                                R.string.reader_back_to_section_line,
                                target.section,
                                target.line,
                            )
                        } else {
                            stringResource(R.string.reader_back_to_line, target.line)
                        },
                    eink = eink,
                    onClick = onBack,
                )
            BackOffer.ToStart ->
                Chip(
                    icon = KendaiIcons.StartAgain,
                    text = stringResource(R.string.reader_start_again),
                    eink = eink,
                    onClick = onStartAgain,
                )
            null -> Unit
        }
    }
}

/** Where the chip over the foot of the page goes back to. */
internal sealed interface BackOffer {
    /** Page [page], where the latest jump started. */
    data class ToPage(val page: Int) : BackOffer

    /**
     * A guide's [line], counting from 1, where the latest jump started, in the [section] its code
     * names, if it has one.
     */
    data class ToLine(val section: String?, val line: Int) : BackOffer

    /** The start of a finished book, to read it again. */
    data object ToStart : BackOffer
}

/**
 * Back to page [back], where the latest jump started, while there's one to go back to; or else back
 * to the start of a finished book ([startAgainOffer]).
 */
internal fun backOfferOf(back: Int?, startAgain: Boolean, further: Further<*>?): BackOffer? =
    back?.let(BackOffer::ToPage) ?: startAgainOffer(startAgain, further)

/**
 * Back to the start of a finished book, if the reader is still where it opened, as [startAgain]
 * says; but not while where another device got [further] is offered, which comes first, so it shows
 * after Stay here if it still applies.
 */
internal fun startAgainOffer(startAgain: Boolean, further: Further<*>?): BackOffer? =
    BackOffer.ToStart.takeIf { startAgain && further == null }

@Composable
private fun Chip(icon: ImageVector, text: String, eink: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier =
            Modifier.minimumInteractiveComponentSize()
                .heightIn(min = 44.dp)
                .shadow(if (eink) 0.dp else 6.dp, WashiCorners.Chip)
                .clip(WashiCorners.Chip)
                .background(colors.background)
                .border(1.dp, colors.primary, WashiCorners.Chip)
                // A page key, as from an e-ink reader's buttons, turns the page while it shows:
                // pressed after a touch, the first would give the chip focus and go no further.
                .focusProperties { canFocus = false }
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = colors.primary,
            modifier = Modifier.size(18.dp),
        )
        Text(text = text, color = colors.primary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}
