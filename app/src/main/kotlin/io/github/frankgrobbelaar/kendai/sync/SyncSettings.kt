package io.github.frankgrobbelaar.kendai.sync

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * What sync keeps of its own, apart from kendai's settings: this device's sync id, the folder sync
 * goes through, and when it last finished there.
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
        }
    }

    /** Notes that a sync through [folder] finished [at] then, unless sync has moved on since. */
    suspend fun synced(folder: String, at: Long) {
        store.edit { if (it[FOLDER] == folder) it[LAST_SYNCED] = at }
    }

    private companion object {
        val DEVICE = stringPreferencesKey("device")
        val FOLDER = stringPreferencesKey("folder")
        val LAST_SYNCED = longPreferencesKey("last_synced")
    }
}
