package io.github.frankgrobbelaar.kendai.sync

import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.frankgrobbelaar.kendai.library.momentAfter
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * What sync keeps of its own, apart from kendai's settings: this device's sync id, the folder sync
 * goes through, when it last finished there, whether one brought in changes dated far ahead, and
 * what the devices that sync there last said of themselves.
 */
class SyncSettings(
    private val store: DataStore<Preferences>,
    private val newId: () -> String = { UUID.randomUUID().toString().filter { it != '-' } },
) {
    /** The folder sync goes through, as a location, or null while sync is off. */
    val folder: Flow<String?> = store.data.map { it[FOLDER] }

    /** When sync last finished through the folder, in milliseconds since the epoch, if it has. */
    val lastSynced: Flow<Long?> = store.data.map { it[LAST_SYNCED] }

    /**
     * Whether a sync brought in changes dated more than a day ahead that Settings › Sync hasn't
     * said yet. It's kept apart from how the last sync went, so neither a sync failing as it went
     * on, nor a file that can't be read, said at every sync, hides it.
     */
    val ahead: Flow<Boolean> = store.data.map { it[AHEAD] == true }

    /**
     * The other devices that sync through the folder, as they last said of themselves ([keep]), but
     * those forgotten ([forget]).
     */
    internal val others: Flow<List<SyncedDevice>> =
        store.data.map { kept ->
            devicesIn(kept, quietly = true)?.devices.orEmpty().filter {
                it.device != kept[DEVICE] && !it.forgotten
            }
        }

    /**
     * This device's sync id, which every change made here is said to be from, made the first time
     * it's asked for. It never leaves the device but in sync files, and isn't backed up, so no
     * other device has it.
     */
    suspend fun device(): String =
        checkNotNull(store.edit { if (it[DEVICE] == null) it[DEVICE] = newId() }[DEVICE])

    /** Syncs through [folder] from now on, or stops syncing if it's null. */
    suspend fun syncThrough(folder: String?) {
        store.edit {
            if (folder == null) it -= FOLDER else it[FOLDER] = folder
            it -= LAST_SYNCED
            it -= AHEAD
            it -= KEPT_DEVICES
        }
    }

    /** Notes that a sync brought in changes dated more than a day ahead, for Settings › Sync. */
    suspend fun broughtAhead() {
        store.edit { it[AHEAD] = true }
    }

    /** Notes that Settings › Sync has said a sync brought in changes dated far ahead. */
    suspend fun saidAhead() {
        store.edit { it -= AHEAD }
    }

    /**
     * What the last sync through the folder made of the devices' file, or null if none has since
     * sync moved on to it.
     */
    internal suspend fun devices(): DevicesFile? = devicesIn(store.data.first(), quietly = false)

    /**
     * What the last sync made of the devices' file, as [kept]; none if it can't be read, as every
     * reader asks, and the next sync keeps it again. A sync reading it says so, but not one of the
     * readers, [quietly], as they read it again at each change to sync's settings.
     */
    private fun devicesIn(kept: Preferences, quietly: Boolean): DevicesFile? {
        val text = kept[KEPT_DEVICES] ?: return null
        return try {
            devicesIn(text)
        } catch (_: IllegalArgumentException) {
            // A SerializationException; its message can quote the devices' names.
            if (!quietly) Log.w(TAG, "The devices kept from the last sync can't be read")
            null
        }
    }

    /**
     * Keeps [devices], what a sync through [folder] made of the devices' file, with what's kept
     * already, unless sync has moved on since: the devices that sync through one folder needn't
     * through another. Taken together, so a device forgotten as the sync ran stays forgotten.
     */
    internal suspend fun keep(folder: String, devices: DevicesFile) {
        store.edit {
            if (it[FOLDER] != folder) return@edit
            val kept = devicesIn(it, quietly = true)
            it[KEPT_DEVICES] = textOf(mergedDevices(listOfNotNull(kept, devices)))
        }
    }

    /**
     * Forgets the device with the sync id [device], as one reset, reinstalled or given away: it's
     * said to be forgotten a moment after it last said itself, so it's listed no more here, nor on
     * the others once they've synced, till it says itself again.
     */
    internal suspend fun forget(device: String) {
        store.edit { kept ->
            val devices = devicesIn(kept, quietly = true) ?: return@edit
            val said = devices.devices.find { it.device == device && !it.forgotten } ?: return@edit
            val forgotten = said.copy(at = momentAfter(said.at), kind = FORGOTTEN)
            kept[KEPT_DEVICES] =
                textOf(mergedDevices(listOf(devices, DevicesFile(SYNC_VERSION, listOf(forgotten)))))
        }
    }

    /** Notes that a sync through [folder] finished [at] then, unless sync has moved on since. */
    suspend fun synced(folder: String, at: Long) {
        store.edit { if (it[FOLDER] == folder) it[LAST_SYNCED] = at }
    }

    private companion object {
        const val TAG = "SyncSettings"
        val DEVICE = stringPreferencesKey("device")
        val FOLDER = stringPreferencesKey("folder")
        val LAST_SYNCED = longPreferencesKey("last_synced")
        val AHEAD = booleanPreferencesKey("ahead")
        val KEPT_DEVICES = stringPreferencesKey("devices")
    }
}
