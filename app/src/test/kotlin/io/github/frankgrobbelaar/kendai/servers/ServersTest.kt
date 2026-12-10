package io.github.frankgrobbelaar.kendai.servers

import io.github.frankgrobbelaar.kendai.MemoryStore
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun `removing a server forgets its secret first, so one left behind asks to sign in`() =
        runTest {
            val store = ServerStore(MemoryStore())
            var savedWhenForgotten: Boolean? = null
            val watched =
                object : Secrets {
                    override suspend fun read(serverId: String) = Secret()

                    override suspend fun write(serverId: String, secret: Secret) = Unit

                    override suspend fun forget(serverId: String) {
                        savedWhenForgotten = store.servers.first().any { it.id == serverId }
                    }
                }
            val servers = Servers(store, watched)
            servers.save(nas, Secret(password = "test-1"))

            servers.remove("nas")

            assertEquals(true, savedWhenForgotten)
            assertNull(servers.find("nas"))
        }

    @Test
    fun `secrets are sealed and opened off the thread that asks, which may be the main one`() =
        runBlocking {
            val threads = CopyOnWriteArrayList<String>()
            val noting =
                object : SecretCipher {
                    override fun seal(plain: ByteArray) = plain.also {
                        threads += Thread.currentThread().name
                    }

                    override fun open(sealed: ByteArray) = sealed.also {
                        threads += Thread.currentThread().name
                    }
                }
            val stored = StoredSecrets(MemoryStore(), noting)

            Executors.newSingleThreadExecutor { Thread(it, "asking") }
                .asCoroutineDispatcher()
                .use { asking ->
                    withContext(asking) {
                        stored.write("nas", Secret(password = "test-1"))
                        stored.read("nas")
                    }
                }

            assertEquals(2, threads.size)
            // Coroutines' debug mode adds the coroutine to a thread's name.
            assertTrue(threads.none { it.startsWith("asking") })
        }

    @Test
    fun `a secret sealed too short to hold anything is one that can't be opened`() = runTest {
        val store = MemoryStore()
        val clipped =
            object : SecretCipher {
                override fun seal(plain: ByteArray) = ByteArray(5)

                override fun open(sealed: ByteArray) = sealed
            }
        StoredSecrets(store, clipped).write("nas", Secret(password = "test-1"))

        val failure = runCatching { StoredSecrets(store, KeystoreCipher()).read("nas") }

        assertTrue(failure.exceptionOrNull() is SecretLost)
    }

    @Test
    fun `a secret is never printed, should one ever be logged`() {
        val secret = Secret(password = "test-1", privateKey = "test-2", passphrase = "test-3")

        assertEquals("Secret(…)", secret.toString())
    }
}
