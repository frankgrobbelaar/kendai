package io.github.frankgrobbelaar.kendai.ui.servers

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.kit.deviceWord
import io.github.frankgrobbelaar.kendai.ui.kit.ruleAbove
import io.github.frankgrobbelaar.kendai.ui.theme.PlexMono
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners

/**
 * Settings › Add a server, as on the design's board 2.1: SMB or SFTP, each said in a line, how to
 * reach a server from away, and where passwords are kept.
 */
@Composable
fun AddServerScreen(
    onPick: (Server.Kind) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxSize()) {
        KendaiTopBar(title = stringResource(R.string.add_server_title), onBack = onBack)
        Column(
            modifier =
                Modifier.weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.add_server_intro),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(bottom = 4.dp),
            )
            KindOption(
                icon = KendaiIcons.Nas,
                title = stringResource(R.string.kind_smb),
                body = stringResource(R.string.kind_smb_body),
                onClick = { onPick(Server.Kind.Smb) },
            )
            KindOption(
                icon = KendaiIcons.Terminal,
                title = stringResource(R.string.kind_sftp),
                body = stringResource(R.string.kind_sftp_body),
                onClick = { onPick(Server.Kind.Sftp) },
            )
            TailscaleTip(Modifier.padding(top = 12.dp))
        }
        Row(
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                KendaiIcons.Lock,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(R.string.add_server_secrets, deviceWord()),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

/** One kind of server, in a tile: its icon, its name, and what it's for. */
@Composable
private fun KindOption(
    icon: ImageVector,
    title: String,
    body: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(WashiCorners.Tile)
                .border(Washi.ruleWidth, colors.outlineVariant, WashiCorners.Tile)
                .background(colors.surfaceContainer)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(start = 16.dp, end = 12.dp, top = 18.dp, bottom = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.size(44.dp).clip(WashiCorners.Button).background(colors.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = colors.primary)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall.copy(fontSize = 17.sp))
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                color = colors.onSurfaceVariant,
            )
        }
        Icon(
            KendaiIcons.Chevron,
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** Reaching a server from away: Tailscale, and the server's tailnet name, in type. */
@Composable
private fun TailscaleTip(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val example = stringResource(R.string.tailscale_example)
    val tip = stringResource(R.string.tailscale_tip, example)
    val at = tip.indexOf(example)
    Row(
        modifier = modifier.fillMaxWidth().ruleAbove().padding(top = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            KendaiIcons.Info,
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text =
                buildAnnotatedString {
                    append(tip)
                    if (at >= 0) {
                        addStyle(
                            SpanStyle(
                                fontFamily = PlexMono,
                                fontSize = 13.sp,
                                color = colors.onSurface,
                            ),
                            at,
                            at + example.length,
                        )
                    }
                },
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
            color = colors.onSurfaceVariant,
        )
    }
}
