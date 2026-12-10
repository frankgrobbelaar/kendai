package io.github.frankgrobbelaar.kendai.servers

import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray

/** The servers the user added, in the order they were added. Nothing secret is kept here. */
class ServerStore(private val store: DataStore<Preferences>) {

    val servers: Flow<List<Server>> = store.data.map(::decode)

    /** Adds [server], or replaces the one with its id in place. */
    suspend fun save(server: Server) {
        store.edit { prefs ->
            val servers = decode(prefs)
            val index = servers.indexOfFirst { it.id == server.id }
            val updated =
                if (index < 0) servers + server
                else servers.toMutableList().apply { set(index, server) }
            prefs[SERVERS] = json.encodeToString(updated)
        }
    }

    suspend fun remove(id: String) {
        store.edit { prefs ->
            prefs[SERVERS] = json.encodeToString(decode(prefs).filterNot { it.id == id })
        }
    }

    /**
     * The servers saved. One that can't be read, as from a kendai that kept them otherwise, is left
     * out rather than taking the rest with it, and goes for good when another is saved.
     */
    private fun decode(prefs: Preferences): List<Server> =
        entriesOf(prefs[SERVERS]).mapNotNull { entry ->
            readable("a saved server") { json.decodeFromJsonElement<Server>(entry) }
        }

    /** Each server [saved] holds, as yet unread: none if it isn't a list at all. */
    private fun entriesOf(saved: String?): List<JsonElement> =
        saved
            ?.let { readable("the saved servers") { json.parseToJsonElement(it).jsonArray } }
            .orEmpty()

    private companion object {
        const val TAG = "ServerStore"
        val SERVERS = stringPreferencesKey("servers")
        val json = Json { ignoreUnknownKeys = true }

        /**
         * What [read] gives, or nothing if what's kept can't be read as [what], which is logged.
         */
        inline fun <T> readable(what: String, read: () -> T): T? =
            try {
                read()
            } catch (e: IllegalArgumentException) {
                // How kotlinx.serialization says what it was given isn't what it was asked for.
                Log.w(TAG, "Couldn't read $what", e)
                null
            }
    }
}
