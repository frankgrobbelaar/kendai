package io.github.frankgrobbelaar.kendai.files

import io.github.frankgrobbelaar.kendai.servers.Secret
import io.github.frankgrobbelaar.kendai.servers.Secrets
import io.github.frankgrobbelaar.kendai.servers.Server
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.testcontainers.DockerClientFactory
import org.testcontainers.containers.GenericContainer
import org.testcontainers.containers.wait.strategy.Wait
import org.testcontainers.images.builder.Transferable
import org.testcontainers.utility.DockerImageName

/**
 * SmbFileSystem against a real Samba server in Docker, with a password made afresh for each run. CI
 * always has Docker; without it, as on a PC that hasn't got it, these tests are skipped.
 */
class SmbFileSystemTest {
    private class OneSecret(val secret: Secret) : Secrets {
        override suspend fun read(serverId: String) = secret

        override suspend fun write(serverId: String, secret: Secret) = Unit

        override suspend fun forget(serverId: String) = Unit
    }

    private fun smb(share: String = "Media", typed: String = password) =
        SmbFileSystem(
            Server(
                id = "nas",
                name = "NAS",
                kind = Server.Kind.Smb,
                host = samba.host,
                port = samba.getMappedPort(SMB_PORT),
                share = share,
                username = "sam",
            ),
            OneSecret(Secret(password = typed)),
        )

    /** Lists [path], expecting [T] to be thrown. */
    private inline fun <reified T : FileSystemException> refusal(
        files: SmbFileSystem,
        path: String = "/",
    ): T = assertThrows(T::class.java) { runBlocking { files.list(path) } }

    @Test
    fun `lists a share with a username and password`() {
        smb().use { files ->
            val entries = runBlocking { files.list("/") }.associateBy { it.name }

            // The image may keep files of its own in the share; ours must be there.
            assertTrue(entries.keys.containsAll(setOf("hello.txt", "Books")))
            assertEquals(5L, entries.getValue("hello.txt").size)
            assertEquals("/Books", entries.getValue("Books").path)
            assertTrue(entries.getValue("Books").isFolder)
            assertEquals(
                setOf("a.epub", "big.bin"),
                runBlocking { files.list("/Books") }.map { it.name }.toSet(),
            )
        }
    }

    @Test
    fun `opens a file to read from anywhere in it, a little or a lot at a time`() {
        smb().use { files ->
            runBlocking { files.open("/Books/big.bin") }
                .use { source ->
                    assertEquals(BIG.toLong(), source.size)
                    assertArrayEquals(BIG_BYTES.copyOfRange(7, 107), source.bytesAt(7, 100))
                    assertArrayEquals(
                        BIG_BYTES.copyOfRange(1000, BIG),
                        source.bytesAt(1000, BIG - 1000),
                    )
                }
        }
    }

    @Test
    fun `a wrong password is turned down`() {
        smb(typed = "not-$password").use { files ->
            refusal<FileSystemException.AuthFailed>(files)
        }
    }

    @Test
    fun `a share that isn't there says so`() {
        smb(share = "Gone").use { files -> refusal<FileSystemException.ShareMissing>(files) }
    }

    @Test
    fun `a share that isn't there can still say which shares there are`() {
        smb(share = "Gone").use { files ->
            val shares = runBlocking { files.shares() }

            assertTrue("Media" in shares)
            // IPC$ is a share of pipes, not of files.
            assertFalse(shares.any { it.endsWith("$") })
        }
    }

    @Test
    fun `a wrong password can't list the shares either`() {
        smb(share = "Gone", typed = "not-$password").use { files ->
            assertThrows(FileSystemException.AuthFailed::class.java) {
                runBlocking { files.shares() }
            }
        }
    }

    @Test
    fun `a folder that isn't there says so`() {
        smb().use { files -> refusal<FileSystemException.NotFound>(files, "/Gone") }
    }

    companion object {
        private const val SMB_PORT = 445
        private val password = UUID.randomUUID().toString()
        private lateinit var samba: GenericContainer<*>
        private const val BIG = 300 * 1024
        private val BIG_BYTES = Random(3).nextBytes(BIG)

        @BeforeClass
        @JvmStatic
        fun startSamba() {
            assumeTrue(
                "Docker isn't available, so the Samba tests are skipped",
                DockerClientFactory.instance().isDockerAvailable,
            )
            samba =
                GenericContainer(DockerImageName.parse("dperson/samba:latest"))
                    .withExposedPorts(SMB_PORT)
                    .withCommand("-u", "sam;$password", "-s", "Media;/media;yes;no;no;sam", "-p")
                    .withCopyToContainer(Transferable.of("hello"), "/media/hello.txt")
                    .withCopyToContainer(Transferable.of("a book"), "/media/Books/a.epub")
                    .withCopyToContainer(Transferable.of(BIG_BYTES), "/media/Books/big.bin")
                    .waitingFor(Wait.forListeningPort())
            samba.start()
        }

        @AfterClass
        @JvmStatic
        fun stopSamba() {
            if (::samba.isInitialized) samba.stop()
        }
    }
}
