package io.github.frankgrobbelaar.kendai.servers

import io.github.frankgrobbelaar.kendai.MemoryStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ServersTest {
    private val secretStore = MemoryStore()
    private val secrets = StoredSecrets(secretStore, ReversingCipher())
    private val servers = Servers(ServerStore(MemoryStore()), secrets)

    private val nas =
        Server("nas", "NAS", Server.Kind.Smb, "nas", 445, share = "Media", username = "sam")
    private val seedbox = Server("seedbox", "Seedbox", Server.Kind.Sftp, "seedbox", 22)

    @Test
    fun `servers keep the order they were added in, and an edit stays in place`() = runTest {
        servers.save(nas, Secret(password = "test-1"))
        servers.save(seedbox, Secret(password = "test-2"))
        servers.save(nas.copy(name = "Media box"), Secret(password = "test-3"))

        assertEquals(listOf("Media box", "Seedbox"), servers.all.first().map { it.name })
        assertEquals("test-3", servers.secret("nas").password)
    }

    @Test
    fun `a secret is stored sealed, never as it was typed`() = runTest {
        servers.save(nas, Secret(password = "plain-test-words"))

        val stored = secretStore.data.first().asMap().values.single() as String

        assertFalse("plain-test-words" in stored)
        assertEquals("plain-test-words", servers.secret("nas").password)
    }

    @Test
    fun `removing a server forgets its secret too`() = runTest {
        servers.save(nas, Secret(password = "test-1"))

        servers.remove("nas")

        assertEquals(emptyList<Server>(), servers.all.first())
        assertEquals(Secret(), servers.secret("nas"))
        assertNull(servers.find("nas"))
    }

    @Test
    fun `a secret is never printed, should one ever be logged`() {
        val secret = Secret(password = "test-1", privateKey = "test-2", passphrase = "test-3")

        assertEquals("Secret(…)", secret.toString())
    }
}
