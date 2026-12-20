package io.github.frankgrobbelaar.kendai.ui.sync

import android.icu.text.ListFormatter
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.sync.DeviceKind
import io.github.frankgrobbelaar.kendai.sync.OtherDevice
import io.github.frankgrobbelaar.kendai.sync.SyncProblem
import io.github.frankgrobbelaar.kendai.sync.UserDevice
import io.github.frankgrobbelaar.kendai.ui.kit.EmptyState
import io.github.frankgrobbelaar.kendai.ui.kit.InkButton
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiDialog
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.Menu
import io.github.frankgrobbelaar.kendai.ui.kit.Overline
import io.github.frankgrobbelaar.kendai.ui.kit.RadioRow
import io.github.frankgrobbelaar.kendai.ui.kit.ruleAbove
import io.github.frankgrobbelaar.kendai.ui.kit.ruleUnder
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners
import java.text.NumberFormat
import java.util.Date
import kotlin.math.abs

@Composable
internal fun SyncRoute(
    onBack: () -> Unit,
    onChoose: (serverId: String, folder: String?) -> Unit,
    onAddServer: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SyncViewModel = viewModel(factory = SyncViewModel.Factory),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    SyncScreen(
        state = state,
        actions =
            SyncActions(
                onBack = onBack,
                onChoose = onChoose,
                onAddServer = onAddServer,
                onSyncNow = viewModel::syncNow,
                onForget = viewModel::forget,
                onStop = viewModel::stop,
                onAheadShow = viewModel::saidAhead,
            ),
        modifier = modifier,
    )
}

/**
 * What Sync lets you do: leave ([onBack]), choose a folder on a server ([onChoose]), opening at the
 * one sync goes through if it's on that server, add a server when there's none ([onAddServer]),
 * sync ([onSyncNow]), forget another device, by its sync id ([onForget]), and stop syncing
 * ([onStop]); and what it shows: that a sync brought in changes dated far ahead ([onAheadShow]).
 */
@Immutable
class SyncActions(
    val onBack: () -> Unit = {},
    val onChoose: (serverId: String, folder: String?) -> Unit = { _, _ -> },
    val onAddServer: () -> Unit = {},
    val onSyncNow: () -> Unit = {},
    val onForget: (device: String) -> Unit = {},
    val onStop: () -> Unit = {},
    val onAheadShow: () -> Unit = {},
)

/**
 * Settings › Sync, as on the design's board: what's kept in step, the server and the folder on it
 * that sync goes through, how it last went, and Sync now; More forgets another device and stops
 * syncing. With no servers, it offers to add one.
 */
@Composable
fun SyncScreen(state: SyncUiState, actions: SyncActions, modifier: Modifier = Modifier) {
    val servers = state.servers
    var forgetting by rememberSaveable { mutableStateOf(false) }
    Column(modifier.fillMaxSize()) {
        KendaiTopBar(
            title = stringResource(R.string.sync_title),
            onBack = actions.onBack,
            actions = {
                if (state.folder != null) {
                    SyncMenu(
                        onForget = { forgetting = true }.takeIf { state.others.isNotEmpty() },
                        onStop = actions.onStop,
                    )
                }
            },
        )
        when {
            // Nothing until the servers are read, so it doesn't offer to add one while they are.
            servers == null -> Unit
            servers.isEmpty() && state.folder == null ->
                EmptyState(
                    icon = KendaiIcons.Nas,
                    title = stringResource(R.string.sync_no_servers_title),
                    body = stringResource(R.string.sync_no_servers_body),
                    action = {
                        LinkButton(
                            text = stringResource(R.string.sync_add_server),
                            onClick = actions.onAddServer,
                        )
                    },
                )
            else -> Settings(state, servers, actions, Modifier.weight(1f))
        }
    }
    if (forgetting && state.others.isNotEmpty()) {
        ForgetDialog(
            devices = state.others,
            now = state.now,
            onForget = {
                forgetting = false
                actions.onForget(it)
            },
            onCancel = { forgetting = false },
        )
    }
}

/** What sync keeps in step, its server and folder, how it last went, and Sync now at the foot. */
@Composable
private fun Settings(
    state: SyncUiState,
    servers: List<Server>,
    actions: SyncActions,
    modifier: Modifier = Modifier,
) {
    val folder = state.folder
    Column(modifier) {
        Column(
            modifier =
                Modifier.weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            WhatSyncs()
            Servers(
                servers = servers,
                chosen = folder?.serverId,
                onChoose = { server ->
                    // The folder chooser opens where sync goes through, on its own server.
                    val open = folder?.takeIf { it.serverId == server.id }?.location
                    actions.onChoose(server.id, open)
                },
            )
            if (folder == null) {
                Hint(stringResource(R.string.sync_choose_server))
            } else {
                FolderField(
                    folder = folder,
                    onClick = { folder.serverId?.let { actions.onChoose(it, folder.location) } },
                )
                Status(state, folder, onAheadShow = actions.onAheadShow)
            }
        }
        if (folder != null) {
            InkButton(
                text = stringResource(R.string.sync_now),
                onClick = actions.onSyncNow,
                enabled = !state.syncing,
                modifier =
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
            )
        }
    }
}

/** "Kendai keeps these in step…", then what it keeps, each with a tick. */
@Composable
private fun WhatSyncs(modifier: Modifier = Modifier) {
    val kept =
        listOf(
            R.string.sync_places,
            R.string.sync_bookmarks,
            R.string.sync_highlights,
            R.string.sync_groups,
            R.string.sync_statuses,
            R.string.sync_favourites,
            R.string.sync_hidden,
            R.string.sync_edits,
        )
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = stringResource(R.string.sync_intro),
            style = MaterialTheme.typography.bodyMedium,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            kept.forEach { name ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        KendaiIcons.Done,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(text = stringResource(name), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** The servers to sync through, the one sync goes through chosen; each opens its folders. */
@Composable
private fun Servers(
    servers: List<Server>,
    chosen: String?,
    onChoose: (Server) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Overline(stringResource(R.string.sync_server), Modifier.padding(bottom = 4.dp))
        servers.forEachIndexed { index, server ->
            ServerRow(
                server = server,
                selected = server.id == chosen,
                onClick = { onChoose(server) },
                modifier = if (index < servers.lastIndex) Modifier.ruleUnder() else Modifier,
            )
        }
    }
}

/**
 * A server, by its tile, name and kind, with a radio button saying whether sync goes through it. A
 * tap goes on to choosing a folder on it, as TalkBack says, rather than choosing the server alone.
 */
@Composable
private fun ServerRow(
    server: Server,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .clickable(
                    onClickLabel = stringResource(R.string.sync_choose_folder),
                    role = Role.Button,
                    onClick = onClick,
                )
                .semantics { this.selected = selected },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier =
                Modifier.size(36.dp)
                    .background(colors.surfaceContainer, WashiCorners.Button)
                    .border(Washi.ruleWidth, colors.outlineVariant, WashiCorners.Button),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                KendaiIcons.Nas,
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = server.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text =
                    stringResource(
                        if (server.kind == Server.Kind.Smb) R.string.sync_server_smb
                        else R.string.sync_server_sftp
                    ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
        RadioButton(
            selected = selected,
            onClick = null,
            colors =
                RadioButtonDefaults.colors(
                    selectedColor = colors.primary,
                    unselectedColor = colors.onSurfaceVariant,
                ),
        )
    }
}

/** The folder sync goes through, "NAS › Books", to change; then where kendai keeps its notes. */
@Composable
private fun FolderField(folder: SyncFolder, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val label = syncFolderLabel(folder)
    val described = stringResource(R.string.sync_folder_described, label)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.sync_folder),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant,
        )
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .background(colors.surfaceContainer, WashiCorners.Button)
                    .border(Washi.ruleWidth, colors.outlineVariant, WashiCorners.Button)
                    // A removed server's folders can't be opened: another server's can.
                    .clickable(enabled = folder.server != null, onClick = onClick)
                    .clearAndSetSemantics {
                        contentDescription = described
                        role = Role.Button
                    }
                    .padding(start = 12.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                KendaiIcons.Folder,
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            if (folder.server != null) {
                Text(
                    text = stringResource(R.string.sync_folder_change),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.primary,
                )
            }
        }
        Hint(stringResource(R.string.sync_folder_note))
    }
}

/**
 * How sync last went: syncing, when it last synced and through how many devices, which it names, or
 * not yet, and what went wrong if anything did, and when it's tried again, said as it changes; and
 * that a sync brought in changes dated far ahead, till it's been shown ([onAheadShow]).
 */
@Composable
private fun Status(
    state: SyncUiState,
    folder: SyncFolder,
    onAheadShow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val now = state.now
    val problem = state.problem
    Row(
        modifier =
            modifier.fillMaxWidth().ruleAbove().padding(top = 14.dp).semantics(
                mergeDescendants = true
            ) {
                liveRegion = LiveRegionMode.Polite
            },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            if (problem == null && !state.ahead) KendaiIcons.Synced else KendaiIcons.Info,
            contentDescription = null,
            tint = colors.primary,
            modifier = Modifier.size(22.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = howItWent(state, now),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
            if (state.lastSynced != null && state.devices.isNotEmpty()) {
                Text(
                    text = devicesText(state.devices),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            if (problem != null) {
                // Not while the try is under way.
                Problem(problem, folder, state.retryAt.takeUnless { state.syncing }, now)
            }
            if (state.ahead) {
                val shows by rememberUpdatedState(onAheadShow)
                LaunchedEffect(Unit) { shows() }
                Text(
                    text = stringResource(R.string.sync_ahead),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * What went wrong syncing through [folder], and when the sync that stopped is tried again, if it is
 * ([retryAt]), as it is [now].
 */
@Composable
private fun Problem(
    problem: SyncProblem,
    folder: SyncFolder,
    retryAt: Long?,
    now: Long,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = problemText(problem, folder),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        if (retryAt != null) {
            Text(
                text = retryText(retryAt, now),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

/** More, while syncing is on: Forget a device, while there's another listed, and Stop syncing. */
@Composable
private fun SyncMenu(onForget: (() -> Unit)?, onStop: () -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        IconButton(onClick = { open = true }) {
            Icon(KendaiIcons.More, contentDescription = stringResource(R.string.more_options))
        }
        Menu(expanded = open, onDismissRequest = { open = false }) {
            if (onForget != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.sync_forget_device)) },
                    onClick = {
                        open = false
                        onForget()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.sync_stop)) },
                onClick = {
                    open = false
                    onStop()
                },
            )
        }
    }
}

/**
 * Which of the other [devices] to forget, as one reset, reinstalled or given away: each by its name
 * and when it last synced, as it is [now], so two by one name, as a device reinstalled and what it
 * was before, are told apart.
 */
@Composable
private fun ForgetDialog(
    devices: List<OtherDevice>,
    now: Long,
    onForget: (device: String) -> Unit,
    onCancel: () -> Unit,
) {
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    KendaiDialog(
        title = stringResource(R.string.sync_forget_title),
        onDismiss = onCancel,
        buttons = {
            LinkButton(text = stringResource(R.string.cancel), onClick = onCancel)
            InkButton(
                text = stringResource(R.string.sync_forget),
                onClick = { chosen?.let(onForget) },
                enabled = chosen != null,
            )
        },
    ) {
        Text(
            text = stringResource(R.string.sync_forget_body),
            style = MaterialTheme.typography.bodyMedium,
        )
        Column(Modifier.selectableGroup()) {
            devices.forEach { device ->
                RadioRow(
                    label =
                        stringResource(
                            R.string.sync_forget_which,
                            device.device.name,
                            syncedWhen(device.seen, now),
                        ),
                    selected = device.id == chosen,
                    onClick = { chosen = device.id },
                )
            }
        }
    }
}

@Composable
private fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

/** "NAS › Books": the folder's server, then the folders down to it. */
@Composable
internal fun syncFolderLabel(folder: SyncFolder): String =
    (listOf(folder.server ?: stringResource(R.string.sync_server_removed)) + folder.path)
        .joinToString(" › ")

/** A sync of more books than this says how far it's got: fewer are done before it can be read. */
private const val SHOW_FROM = 200

/** "Syncing…", "Last synced 2 minutes ago · 2 devices", or "Not synced yet", as it is [now]. */
@Composable
private fun howItWent(state: SyncUiState, now: Long): String {
    val last = state.lastSynced
    return when {
        state.syncing -> {
            val progress = state.progress
            if (progress == null || progress.total <= SHOW_FROM) {
                stringResource(R.string.sync_syncing)
            } else {
                pluralStringResource(
                    R.plurals.sync_syncing_books,
                    progress.total,
                    NumberFormat.getIntegerInstance().format(progress.done),
                    NumberFormat.getIntegerInstance().format(progress.total),
                )
            }
        }
        last == null -> stringResource(R.string.sync_never)
        else -> {
            val count = state.devices.size
            stringResource(
                R.string.sync_last_devices,
                lastSynced(last, now),
                pluralStringResource(R.plurals.sync_devices, count, count),
            )
        }
    }
}

/** "Last synced just now", or "Last synced 2 minutes ago", as it is [now]. */
@Composable
private fun lastSynced(last: Long, now: Long): String =
    if (now - last < DateUtils.MINUTE_IN_MILLIS) {
        stringResource(R.string.sync_last_just_now)
    } else {
        stringResource(R.string.sync_last, agoOf(last, now))
    }

/** "Galaxy S24 (this phone) and Galaxy Tab": this device, the first of [devices], then the rest. */
@Composable
private fun devicesText(devices: List<UserDevice>): String {
    val here = devices.first()
    val named =
        when (here.kind) {
            DeviceKind.Tablet -> stringResource(R.string.sync_this_tablet, here.name)
            DeviceKind.EReader -> stringResource(R.string.sync_this_ereader, here.name)
            DeviceKind.Phone,
            null -> stringResource(R.string.sync_this_phone, here.name)
        }
    return ListFormatter.getInstance().format(listOf(named) + devices.drop(1).map { it.name })
}

/**
 * "Trying again at 14:32", by the time of day as the device shows it, or "in a moment" once that's
 * passed, as it is [now]. A time, not "in 4 minutes", so it isn't said again every minute.
 */
@Composable
private fun retryText(at: Long, now: Long): String =
    if (at <= now) {
        stringResource(R.string.sync_retry_soon)
    } else {
        val time = DateFormat.getTimeFormat(LocalContext.current).format(Date(at))
        stringResource(R.string.sync_retry, time)
    }

/**
 * "just now", for a sync less than a minute before [now], or after it, by a clock ahead of this
 * device's; or else "2 minutes ago", as [agoOf] says.
 */
@Composable
private fun syncedWhen(seen: Long, now: Long): String =
    if (now - seen < DateUtils.MINUTE_IN_MILLIS) stringResource(R.string.sync_just_now)
    else agoOf(seen, now)

/** "2 minutes ago", "yesterday", or after a week, the date: "Dec 3". */
private fun agoOf(millis: Long, now: Long): String {
    val said =
        DateUtils.getRelativeTimeSpanString(
                millis,
                now,
                DateUtils.MINUTE_IN_MILLIS,
                DateUtils.FORMAT_ABBREV_MONTH,
            )
            .toString()
    return if (abs(now - millis) < DateUtils.WEEK_IN_MILLIS) {
        said.replaceFirstChar { it.lowercase() }
    } else {
        said
    }
}

/** What went wrong syncing through [folder], and what to do about it. */
@Composable
private fun problemText(problem: SyncProblem, folder: SyncFolder): String =
    when (problem) {
        is SyncProblem.Stopped ->
            stoppedText(problem, folder.server ?: stringResource(R.string.sync_server_removed))
        is SyncProblem.Found -> foundText(problem)
    }

/** What stopped a sync through a folder on [server]. */
@Composable
private fun stoppedText(problem: SyncProblem.Stopped, server: String): String =
    when (problem) {
        SyncProblem.NoAnswer -> stringResource(R.string.sync_no_answer, server)
        SyncProblem.FolderGone -> stringResource(R.string.sync_folder_gone)
        SyncProblem.Locked -> stringResource(R.string.sync_locked, server)
        SyncProblem.ReadOnly -> stringResource(R.string.sync_read_only, server)
        SyncProblem.Full -> stringResource(R.string.sync_full, server)
        SyncProblem.FullOrReadOnly -> stringResource(R.string.sync_full_or_read_only, server)
        SyncProblem.SetUp -> stringResource(R.string.sync_set_up, server)
        SyncProblem.Unexpected -> stringResource(R.string.sync_unexpected)
    }

/** What a sync that finished found. */
@Composable
private fun foundText(problem: SyncProblem.Found): String =
    when (problem) {
        is SyncProblem.Newer ->
            pluralStringResource(R.plurals.sync_newer, problem.files, problem.files)
        is SyncProblem.TooBig ->
            pluralStringResource(R.plurals.sync_too_big, problem.books, problem.books)
        SyncProblem.GroupsTooBig -> stringResource(R.string.sync_groups_too_big)
        is SyncProblem.Unreadable ->
            pluralStringResource(R.plurals.sync_unreadable, problem.files, problem.files)
        SyncProblem.TooLate -> stringResource(R.string.sync_too_late)
    }
