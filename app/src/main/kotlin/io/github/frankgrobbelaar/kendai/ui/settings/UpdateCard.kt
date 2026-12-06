package io.github.frankgrobbelaar.kendai.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ui.kit.InkButton
import io.github.frankgrobbelaar.kendai.ui.kit.RuleButton
import io.github.frankgrobbelaar.kendai.ui.library.sizeLabel
import io.github.frankgrobbelaar.kendai.ui.theme.Literata
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners
import io.github.frankgrobbelaar.kendai.updates.Release
import io.github.frankgrobbelaar.kendai.updates.Update

/** Whether Settings shows [UpdateCard]: there's a new version on offer, on its way or here. */
internal val Update.hasCard: Boolean
    get() =
        this is Update.Available ||
            this is Update.Downloading ||
            this is Update.Ready ||
            this is Update.DownloadFailed

/**
 * A new version, as on the design's board 11.5: what's in it and Download and install, then how far
 * the download is, with Cancel, then Install.
 */
@Composable
internal fun UpdateCard(
    update: Update,
    installed: String,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onInstall: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(WashiCorners.Tile)
                .background(colors.surfaceContainer)
                .border(Washi.ruleWidth, colors.outlineVariant, WashiCorners.Tile)
                .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (update) {
            is Update.Available -> {
                ReadyHeading(update.release, installed)
                Changes(update.release.changes)
                InkButton(
                    text = stringResource(R.string.update_download),
                    onClick = onDownload,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            is Update.Downloading -> {
                ReadyHeading(update.release, installed)
                Changes(update.release.changes)
                Downloading(update, onCancel)
            }
            is Update.Ready -> {
                Heading(
                    title = stringResource(R.string.update_downloaded, update.release.version),
                    detail = stringResource(R.string.update_downloaded_detail),
                )
                InkButton(
                    text = stringResource(R.string.update_install),
                    onClick = onInstall,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            is Update.DownloadFailed -> {
                Heading(
                    title = stringResource(R.string.update_failed, update.release.version),
                    detail = stringResource(R.string.update_failed_detail),
                )
                InkButton(
                    text = stringResource(R.string.update_try_again),
                    onClick = onDownload,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            else -> Unit
        }
    }
}

/** "Kendai 0.2.0 is ready", over the version installed and the download's size. */
@Composable
private fun ReadyHeading(release: Release, installed: String, modifier: Modifier = Modifier) {
    Heading(
        title = stringResource(R.string.update_ready, release.version),
        detail =
            stringResource(R.string.update_ready_detail, installed, sizeLabel(release.apkSize)),
        modifier = modifier,
    )
}

/** Kendai's seal beside a title and a line under it. */
@Composable
private fun Heading(title: String, detail: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            modifier =
                Modifier.size(40.dp)
                    .clip(WashiCorners.Button)
                    .background(colors.primary)
                    .clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.welcome_seal),
                color = colors.onPrimary,
                fontFamily = Literata,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // Only what the card says it's doing is read out as it changes: not the changes.
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

/** What's new, as the release lists it. */
@Composable
private fun Changes(changes: List<String>, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        changes.forEach { change ->
            Row {
                Text(
                    text = "•",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.width(18.dp),
                )
                Text(text = change, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** How far the download is, with Cancel, and what Android does next. */
@Composable
private fun Downloading(
    update: Update.Downloading,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val total = update.release.apkSize
    val fraction = if (total > 0) (update.bytesDone.toFloat() / total).coerceIn(0f, 1f) else 0f
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HorizontalDivider(thickness = Washi.ruleWidth, color = colors.outlineVariant)
        Box(Modifier.padding(top = 6.dp)) {
            Bar(fraction = fraction, track = colors.outlineVariant, fill = colors.primary)
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                // Read out as the download starts; the bytes, which change all along, aren't.
                Text(
                    text = stringResource(R.string.update_downloading),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                Text(
                    text =
                        stringResource(
                            R.string.update_downloaded_of,
                            sizeLabel(update.bytesDone),
                            sizeLabel(total),
                        ),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            RuleButton(text = stringResource(R.string.cancel), onClick = onCancel)
        }
        Text(
            text = stringResource(R.string.update_confirm_next),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
    }
}

/** A 4 dp bar filled as far as [fraction], with round ends. */
@Composable
private fun Bar(fraction: Float, track: Color, fill: Color, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(2.dp)
    Box(
        modifier.fillMaxWidth().height(4.dp).clip(shape).background(track).semantics {
            progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
        }
    ) {
        Box(Modifier.fillMaxWidth(fraction).height(4.dp).clip(shape).background(fill))
    }
}
