package io.github.frankgrobbelaar.kendai.ui.sync

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import io.github.frankgrobbelaar.kendai.files.serverLocation
import io.github.frankgrobbelaar.kendai.files.serverPathOf
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.sync.OtherDevice
import io.github.frankgrobbelaar.kendai.sync.Sync
import io.github.frankgrobbelaar.kendai.sync.SyncProblem
import io.github.frankgrobbelaar.kendai.sync.SyncProgress
import io.github.frankgrobbelaar.kendai.sync.SyncState
import io.github.frankgrobbelaar.kendai.sync.UserDevice
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The folder sync goes through, as the screens name it: on the server called [server], or null if
 * it's been removed, down the folders in [path] from where kendai starts on it.
 */
@Immutable
data class SyncFolder(
    val location: String,
    val server: String?,
    val path: List<String>,
) {
    val serverId: String?
        get() = serverIdOf(location)
}

/** The folder at [location], named among the [servers]. */
internal fun syncFolderOf(location: String, servers: List<Server>): SyncFolder {
    val server = servers.find { it.id == serverIdOf(location) }
    val top = server?.let { serverLocation(it.id, it.root) }
    // A folder outside where kendai starts, as the server's been changed since, is named in full.
    val within =
        if (top != null && (location == top || location.startsWith("$top/"))) {
            location.removePrefix(top)
        } else {
            serverPathOf(location)
        }
    return SyncFolder(location, server?.name, within.split('/').filter { it.isNotEmpty() })
}

@Immutable
data class SyncUiState(
    /**
     * The servers sync can go through, in the order they were added, or null while they're read.
     */
    val servers: List<Server>? = null,
    /** The folder sync goes through, or null while sync is off. */
    val folder: SyncFolder? = null,
    /** When sync last finished through it, in milliseconds since the epoch, if it has. */
    val lastSynced: Long? = null,
    val syncing: Boolean = false,
    /** How far the sync running has got through the books, once it knows how many there are. */
    val progress: SyncProgress? = null,
    /** What went wrong the last time sync ran, if anything did. */
    val problem: SyncProblem? = null,
    /** When the sync that stopped is tried again, in milliseconds since the epoch, if it is. */
    val retryAt: Long? = null,
    /** Whether to say a sync brought in changes dated more than a day ahead. */
    val ahead: Boolean = false,
    /**
     * The user's devices that sync through the folder: this one first, then those that have synced
     * lately, by name.
     */
    val devices: List<UserDevice> = emptyList(),
    /** The others of [devices], to forget one. */
    val others: List<OtherDevice> = emptyList(),
    /**
     * When it is, in milliseconds since the epoch, to say when things were against: read each
     * minute, and as anything else changes.
     */
    val now: Long = 0,
)

/**
 * Settings › Sync: the folder sync goes through, how it's going, Sync now and Stop syncing, said as
 * it is by [clock].
 */
class SyncViewModel(
    private val sync: Sync,
    servers: Flow<List<Server>>,
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    /** Whether this screen has said a sync brought in changes dated far ahead. */
    private val saidAhead = MutableStateFlow(false)

    val state: StateFlow<SyncUiState> =
        combine(sync.state, servers, saidAhead, everyMinute()) { sync: SyncState, all, said, _ ->
                SyncUiState(
                    servers = all,
                    folder = sync.folder?.let { syncFolderOf(it, all) },
                    lastSynced = sync.lastSynced,
                    syncing = sync.syncing,
                    progress = sync.progress,
                    problem = sync.problem,
                    retryAt = sync.retryAt,
                    ahead = sync.ahead || said,
                    devices = sync.devices,
                    others = sync.others,
                    now = clock(),
                )
            }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(STOP_AFTER_MILLIS),
                SyncUiState(),
            )

    fun syncNow() {
        sync.syncNow()
    }

    /** Forgets the device with the sync id [device], as one reset, reinstalled or given away. */
    fun forget(device: String) {
        viewModelScope.launch { sync.forget(device) }
    }

    /** Stops syncing: what's on this device stays, and so does what's in the folder. */
    fun stop() {
        viewModelScope.launch { sync.stop() }
    }

    /**
     * The screen has said a sync brought in changes dated far ahead: it goes on saying so while
     * it's open, so it can be read, and not once it's opened again.
     */
    fun saidAhead() {
        saidAhead.value = true
        viewModelScope.launch { sync.saidAhead() }
    }

    companion object {
        /** Kept alive this long after the screen goes, so turning the device doesn't restart it. */
        private const val STOP_AFTER_MILLIS = 5_000L

        val Factory = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as KendaiApplication).container
                SyncViewModel(container.sync, container.servers.all)
            }
        }
    }
}

/** A beat now and each minute after, so what's said "2 minutes ago" stays true as minutes pass. */
private fun everyMinute(): Flow<Unit> = flow {
    while (true) {
        emit(Unit)
        delay(MINUTE)
    }
}

private const val MINUTE = 60_000L
