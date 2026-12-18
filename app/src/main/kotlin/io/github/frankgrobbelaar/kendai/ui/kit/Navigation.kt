package io.github.frankgrobbelaar.kendai.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ui.theme.Washi

/**
 * The bar along the bottom on phones, below a hairline, as on the design's Kit · Nav, with how many
 * [jobs] there are to see to on Jobs and a dot on Settings while there's a [newVersion].
 */
@Composable
fun KendaiNavigationBar(
    current: Place,
    jobs: Int,
    newVersion: Boolean,
    onSelect: (Place) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rule = MaterialTheme.colorScheme.outlineVariant
    val width = Washi.ruleWidth
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .drawBehind {
                    drawLine(rule, Offset.Zero, Offset(size.width, 0f), width.toPx())
                }
                .navigationBarsPadding()
                .heightIn(min = 76.dp)
                .selectableGroup(),
        horizontalArrangement = Arrangement.SpaceAround,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Place.entries.forEach { place ->
            PlaceItem(
                place,
                selected = place == current,
                count = if (place == Place.Jobs) jobs else 0,
                marked = newVersion && place == Place.Settings,
                onClick = { onSelect(place) },
            )
        }
    }
}

/** The rail down the side on tablets and in wide windows, beside a hairline. */
@Composable
fun KendaiNavigationRail(
    current: Place,
    jobs: Int,
    newVersion: Boolean,
    onSelect: (Place) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rule = MaterialTheme.colorScheme.outlineVariant
    val width = Washi.ruleWidth
    Column(
        modifier =
            modifier
                .fillMaxHeight()
                .width(96.dp)
                .drawBehind {
                    drawLine(
                        rule,
                        Offset(size.width, 0f),
                        Offset(size.width, size.height),
                        width.toPx(),
                    )
                }
                .statusBarsPadding()
                .padding(top = 24.dp)
                .selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Place.entries.forEach { place ->
            PlaceItem(
                place,
                selected = place == current,
                count = if (place == Place.Jobs) jobs else 0,
                marked = newVersion && place == Place.Settings,
                onClick = { onSelect(place) },
            )
        }
    }
}

/**
 * One place: its icon and label, the current one in ink with a 2 dp seal rule under its label, a
 * seal badge on its icon with its [count], if it has one, and a seal dot when it's [marked].
 */
@Composable
private fun PlaceItem(
    place: Place,
    selected: Boolean,
    count: Int,
    marked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val color = if (selected || Washi.eink) colors.onSurface else colors.onSurfaceVariant
    val seal = colors.primary
    val newVersion = stringResource(R.string.updates_badge)
    val toSeeTo = pluralStringResource(R.plurals.jobs_badge, count, count)
    Column(
        modifier =
            modifier
                .widthIn(min = 88.dp)
                .selectable(selected = selected, role = Role.Tab, onClick = onClick)
                // On the tab itself, which TalkBack reads, rather than on its icon.
                .semantics {
                    if (marked) stateDescription = newVersion
                    if (count > 0) stateDescription = toSeeTo
                }
                .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box {
            Icon(
                place.icon,
                contentDescription = null,
                tint = color,
                modifier =
                    if (!marked) Modifier
                    else
                        Modifier.drawWithContent {
                            drawContent()
                            val radius = DOT_RADIUS.toPx()
                            drawCircle(seal, radius, Offset(size.width - radius, radius))
                        },
            )
            if (count > 0) Badge(count, Modifier.offset(x = 18.dp, y = (-5).dp))
        }
        Text(
            text = stringResource(place.label),
            style =
                MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold
                ),
            color = color,
            modifier =
                Modifier.drawBehind {
                    if (selected) {
                        val y = size.height + 1.dp.toPx()
                        drawLine(seal, Offset(0f, y), Offset(size.width, y), 2.dp.toPx())
                    }
                },
        )
    }
}

/** How many there are to see to, as on the design's Jobs tab: white on a seal pill. */
@Composable
private fun Badge(count: Int, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier =
            modifier
                .heightIn(min = 18.dp)
                .widthIn(min = 18.dp)
                .background(colors.primary, RoundedCornerShape(9.dp))
                .padding(horizontal = 5.dp)
                // The tab says how many itself.
                .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = count.toString(),
            color = colors.onPrimary,
            fontSize = 11.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

/** The seal dot marking a place, as on the design's Jobs count, but without a number. */
private val DOT_RADIUS = 4.dp
