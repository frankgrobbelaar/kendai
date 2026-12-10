package io.github.frankgrobbelaar.kendai.servers

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.frankgrobbelaar.kendai.MemoryStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Saved servers as they're kept, read back whatever's become of them. */
@RunWith(RobolectricTestRunner::class)
class ServerStoreTest {
    private val prefs = MemoryStore()
    private val store = ServerStore(prefs)
    private val nas = Server("nas", "NAS", Server.Kind.Smb, "nas", 445, share = "Media")

    @Test
    fun `a saved server that can't be read is left out, rather than closing kendai`() = runTest {
        store.save(nas)
        // As a kendai that kept servers otherwise might have left one: its port in words.
        prefs.edit {
            it[SERVERS] =
                it[SERVERS].orEmpty().removeSuffix("]") + """,{"id":"odd","port":"twenty-two"}]"""
        }

        assertEquals(listOf(nas), store.servers.first())
    }

    @Test
    fun `saved servers that aren't a list at all are none`() = runTest {
        prefs.edit { it[SERVERS] = "Not a list" }

        assertEquals(emptyList<Server>(), store.servers.first())
    }

    private companion object {
        val SERVERS = stringPreferencesKey("servers")
    }
}
