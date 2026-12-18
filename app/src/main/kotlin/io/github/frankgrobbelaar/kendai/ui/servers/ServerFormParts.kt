package io.github.frankgrobbelaar.kendai.ui.servers

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.library.ServerLibrary
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.kit.InkButton
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiDialog
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.Overline
import io.github.frankgrobbelaar.kendai.ui.kit.RuleButton
import io.github.frankgrobbelaar.kendai.ui.kit.SealButton
import io.github.frankgrobbelaar.kendai.ui.kit.deviceWord
import io.github.frankgrobbelaar.kendai.ui.theme.PlexMono
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners

/** The private key in use, with Change; or a button to choose one. */
@Composable
internal fun KeyFileCard(keyName: String?, onPick: () -> Unit, modifier: Modifier = Modifier) {
    if (keyName == null) {
        RuleButton(
            text = stringResource(R.string.key_choose),
            onClick = onPick,
            modifier = modifier.fillMaxWidth(),
        )
        return
    }
    val colors = MaterialTheme.colorScheme
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(WashiCorners.Button)
                .background(colors.surfaceContainer)
                .border(Washi.ruleWidth, colors.outlineVariant, WashiCorners.Button)
                .padding(start = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(KendaiIcons.Key, contentDescription = null, tint = colors.primary)
        Column(Modifier.weight(1f)) {
            Text(text = keyName, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = stringResource(R.string.key_from_device, deviceWord()),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
        LinkButton(text = stringResource(R.string.key_change), onClick = onPick)
    }
}

/**
 * The foot of the form: what went wrong and Connect, or what's being checked and Cancel. A share
 * that isn't there comes with the server's shares, one tap from the Share field.
 */
@Composable
internal fun ConnectBar(
    state: ServerFormUiState,
    actions: ServerFormActions,
    modifier: Modifier = Modifier,
    localNetworkBlocked: Boolean = false,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 22.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.step == ServerFormUiState.Step.Connecting) {
            Connecting(state)
            RuleButton(
                text = stringResource(R.string.cancel),
                onClick = actions.onCancel,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            state.failure?.let { FailureNote(text = failureText(it, state, localNetworkBlocked)) }
            val missing = state.failure as? ServerFormUiState.Failure.ShareMissing
            if (missing != null && missing.shares.isNotEmpty()) {
                // A server with many shares scrolls them, so Connect stays in reach.
                ShareChoices(
                    shares = missing.shares,
                    onPick = actions.onUseShare,
                    modifier =
                        Modifier.heightIn(max = 136.dp).verticalScroll(rememberScrollState()),
                )
            }
            InkButton(
                text = stringResource(if (state.editing) R.string.save else R.string.connect),
                onClick = connectAction(state, actions, localNetworkBlocked),
                enabled = state.canConnect,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** Connect, or Save: kept off the home network, it asks to be let on it first. */
internal fun connectAction(
    state: ServerFormUiState,
    actions: ServerFormActions,
    localNetworkBlocked: Boolean,
): () -> Unit =
    if (state.keptOffHomeNetwork(localNetworkBlocked)) actions.onAllowHomeNetwork
    else actions.onConnect

/** Which server is being reached, and what's being checked there. */
@Composable
private fun Connecting(state: ServerFormUiState, modifier: Modifier = Modifier) {
    Column(
        modifier =
            modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = stringResource(R.string.connecting_to, state.hostName),
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            text =
                stringResource(
                    if (state.kind == Server.Kind.Smb) R.string.connecting_smb
                    else R.string.connecting_sftp
                ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun FailureNote(text: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(WashiCorners.Button)
                .background(colors.primaryContainer)
                .padding(12.dp)
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            KendaiIcons.Info,
            contentDescription = null,
            tint = colors.onPrimaryContainer,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = colors.onPrimaryContainer,
        )
    }
}

/** The shares a server has, as pills to tap, for when the one asked for isn't there. */
@Composable
private fun ShareChoices(
    shares: List<String>,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        shares.forEach { share ->
            OutlinedButton(
                onClick = { onPick(share) },
                shape = WashiCorners.Chip,
                colors =
                    ButtonDefaults.outlinedButtonColors(
                        containerColor = colors.surfaceContainer,
                        contentColor = colors.onSurface,
                    ),
                border = BorderStroke(Washi.ruleWidth, colors.outlineVariant),
                contentPadding = PaddingValues(horizontal = 14.dp),
            ) {
                Text(
                    text = share,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun failureText(
    failure: ServerFormUiState.Failure,
    state: ServerFormUiState,
    localNetworkBlocked: Boolean,
): String {
    val host = state.hostName
    return when (failure) {
        ServerFormUiState.Failure.Unreachable,
        ServerFormUiState.Failure.UnknownName,
        ServerFormUiState.Failure.Refused -> networkFailureText(failure, state, localNetworkBlocked)
        ServerFormUiState.Failure.LoginRefused -> stringResource(R.string.fail_login, host)
        ServerFormUiState.Failure.GuestRefused -> stringResource(R.string.fail_guest, host)
        ServerFormUiState.Failure.BadKey,
        ServerFormUiState.Failure.NotAKey,
        ServerFormUiState.Failure.KeyUnreadable,
        ServerFormUiState.Failure.KeyTooBig,
        ServerFormUiState.Failure.SecurityKey -> keyFailureText(failure)
        is ServerFormUiState.Failure.ShareMissing,
        ServerFormUiState.Failure.ShareUnavailable -> shareFailureText(failure, state)
        ServerFormUiState.Failure.Locked -> stringResource(R.string.fail_locked, host)
        ServerFormUiState.Failure.FolderMissing ->
            stringResource(R.string.fail_folder, state.draft.folder.trim().ifEmpty { "/" }, host)
        ServerFormUiState.Failure.Unreadable -> stringResource(R.string.fail_unreadable, host)
        ServerFormUiState.Failure.Incompatible -> stringResource(R.string.fail_incompatible, host)
        is ServerFormUiState.Failure.Unexpected ->
            stringResource(R.string.fail_unexpected, failure.detail)
    }
}

/** Why the server couldn't be reached: kendai kept off the home network, or as the network said. */
@Composable
private fun networkFailureText(
    failure: ServerFormUiState.Failure,
    state: ServerFormUiState,
    localNetworkBlocked: Boolean,
): String {
    val host = state.hostName
    return when {
        state.keptOffHomeNetwork(localNetworkBlocked) ->
            stringResource(R.string.fail_local_network, host)
        failure == ServerFormUiState.Failure.UnknownName ->
            stringResource(R.string.fail_unknown_name, host)
        failure == ServerFormUiState.Failure.Refused ->
            stringResource(R.string.fail_refused, host, stringResource(serviceOf(state.kind)))
        else -> stringResource(R.string.fail_unreachable, host)
    }
}

/**
 * Whether the server couldn't be reached as Android is keeping kendai off the home network, as far
 * as can be told: kendai is [blocked] from it, and the server looks to be there.
 */
private fun ServerFormUiState.keptOffHomeNetwork(blocked: Boolean) =
    blocked &&
        (failure == ServerFormUiState.Failure.Unreachable ||
            failure == ServerFormUiState.Failure.Refused)

/**
 * Why the private key won't do: a file that can't be read or is too big to be one, not a key, one
 * that can't be opened, or one on a security key.
 */
@Composable
private fun keyFailureText(failure: ServerFormUiState.Failure): String =
    stringResource(
        when (failure) {
            ServerFormUiState.Failure.KeyUnreadable -> R.string.fail_key_unreadable
            ServerFormUiState.Failure.KeyTooBig -> R.string.fail_key_too_big
            ServerFormUiState.Failure.NotAKey -> R.string.fail_not_a_key
            ServerFormUiState.Failure.SecurityKey -> R.string.fail_security_key
            else -> R.string.fail_bad_key
        }
    )

/** Why the share wouldn't open: it isn't there, with or without others to pick, or won't open. */
@Composable
private fun shareFailureText(
    failure: ServerFormUiState.Failure,
    state: ServerFormUiState,
): String {
    val text =
        when {
            failure is ServerFormUiState.Failure.ShareMissing && failure.shares.isNotEmpty() ->
                R.string.fail_share_choose
            failure is ServerFormUiState.Failure.ShareMissing -> R.string.fail_share
            else -> R.string.fail_share_unavailable
        }
    return stringResource(text, state.shareName, state.hostName)
}

/**
 * The server's key, to check before kendai trusts it, as on the design's board 2.3: the first time
 * it connects, or when the key changed since it was trusted.
 */
@Composable
internal fun TrustDialog(
    name: String,
    trust: ServerFormUiState.Step.Trust,
    onTrust: () -> Unit,
    onCancel: () -> Unit,
) {
    val changed = trust.replaces != null
    KendaiDialog(
        title =
            stringResource(if (changed) R.string.key_changed_title else R.string.trust_title, name),
        onDismiss = onCancel,
        icon = KendaiIcons.Key,
        buttons = {
            RuleButton(
                text = stringResource(if (changed) R.string.keep_blocked else R.string.cancel),
                onClick = onCancel,
            )
            InkButton(
                text = stringResource(if (changed) R.string.trust_new_key else R.string.trust),
                onClick = onTrust,
            )
        },
    ) {
        Text(
            text =
                if (changed) stringResource(R.string.key_changed_body)
                else stringResource(R.string.trust_body, name),
            style = MaterialTheme.typography.bodyMedium,
        )
        trust.replaces?.let {
            HostKeyBox(it.fingerprint, label = stringResource(R.string.key_trusted, it.type))
        }
        HostKeyBox(
            trust.key.fingerprint,
            label =
                stringResource(
                    if (changed) R.string.key_sent_now else R.string.trust_key_type,
                    trust.key.type,
                ),
        )
        if (!changed) {
            Text(
                text = stringResource(R.string.trust_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A key's fingerprint, in type so it can be checked a character at a time. */
@Composable
private fun HostKeyBox(fingerprint: String, label: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(WashiCorners.Button)
                .background(colors.surface)
                .border(Washi.ruleWidth, colors.outlineVariant, WashiCorners.Button)
                .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Overline(label)
        Text(
            text = fingerprint,
            style =
                MaterialTheme.typography.bodySmall.copy(
                    fontFamily = PlexMono,
                    fontSize = 13.sp,
                    lineHeight = 19.5.sp,
                ),
        )
    }
}

/**
 * Removing a server asks once, saying what goes: kendai's way in, the library's folders on it with
 * their books, and its books kept offline; and what stays: the server's files, and places,
 * bookmarks and highlights.
 */
@Composable
internal fun RemoveDialog(
    name: String,
    held: ServerLibrary.Held,
    onRemove: () -> Unit,
    onCancel: () -> Unit,
) {
    val body = listOf(stringResource(R.string.remove_server_body, name)) + whatLeaves(held)
    KendaiDialog(
        title = stringResource(R.string.remove_server_title, name),
        onDismiss = onCancel,
        buttons = {
            LinkButton(text = stringResource(R.string.cancel), onClick = onCancel)
            SealButton(text = stringResource(R.string.remove_server), onClick = onRemove)
        },
    ) {
        Text(text = body.joinToString(" "), style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * What leaves the library with a server: its folders, and their books that aren't anywhere else in
 * the library. A book in another library folder too stays. Its books kept offline leave the device.
 */
@Composable
private fun whatLeaves(held: ServerLibrary.Held): List<String> {
    val folders = held.folders
    val books = pluralStringResource(R.plurals.count_books, held.leaving, held.leaving)
    val kept =
        if (held.kept == 0) null
        else pluralStringResource(R.plurals.remove_server_kept, held.kept, held.kept)
    return when {
        folders == 0 -> listOfNotNull(kept)
        held.leaving > 0 ->
            listOfNotNull(
                pluralStringResource(R.plurals.remove_server_folders, folders, folders, books),
                kept,
                stringResource(R.string.remove_server_keeps),
            )
        else ->
            listOfNotNull(
                pluralStringResource(R.plurals.remove_server_only_folders, folders, folders),
                if (held.books == 0) null
                else pluralStringResource(R.plurals.remove_server_books_stay, held.books),
                kept,
            )
    }
}

/**
 * A new share takes the server's folders out of the library, so it's asked about first, with how
 * many of its books [kept] offline leave the device unless they're found again on the new one.
 */
@Composable
internal fun ShareChangeDialog(
    name: String,
    share: String,
    kept: Int,
    onChange: () -> Unit,
    onCancel: () -> Unit,
) {
    val body =
        listOfNotNull(
            stringResource(R.string.share_change_body, name, share),
            if (kept == 0) null else pluralStringResource(R.plurals.share_change_kept, kept, kept),
        )
    KendaiDialog(
        title = stringResource(R.string.share_change_title),
        onDismiss = onCancel,
        buttons = {
            LinkButton(text = stringResource(R.string.cancel), onClick = onCancel)
            SealButton(text = stringResource(R.string.share_change_confirm), onClick = onChange)
        },
    ) {
        Text(text = body.joinToString(" "), style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * Asks to save what's typed before choosing the folders on the server called [name], as they're
 * chosen on the server as saved. Save checks it works, as ever, then goes on to them.
 */
@Composable
internal fun SaveFirstDialog(
    name: String,
    canSave: Boolean,
    onSave: () -> Unit,
    onCancel: () -> Unit,
) {
    KendaiDialog(
        title = stringResource(R.string.save_first_title),
        onDismiss = onCancel,
        buttons = {
            RuleButton(text = stringResource(R.string.cancel), onClick = onCancel)
            InkButton(text = stringResource(R.string.save), onClick = onSave, enabled = canSave)
        },
    ) {
        Text(
            text = stringResource(R.string.save_first_body, name),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** What a server must have switched on for kendai to connect to it. */
private fun serviceOf(kind: Server.Kind): Int =
    if (kind == Server.Kind.Sftp) R.string.service_ssh else R.string.service_smb
