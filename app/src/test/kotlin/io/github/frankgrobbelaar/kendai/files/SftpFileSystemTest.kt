package io.github.frankgrobbelaar.kendai.files

import io.github.frankgrobbelaar.kendai.servers.Secret
import io.github.frankgrobbelaar.kendai.servers.Secrets
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import net.schmizz.sshj.common.Buffer
import org.apache.sshd.common.config.keys.writer.openssh.OpenSSHKeyEncryptionContext
import org.apache.sshd.common.config.keys.writer.openssh.OpenSSHKeyPairResourceWriter
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory
import org.apache.sshd.common.keyprovider.KeyPairProvider
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.auth.password.PasswordAuthenticator
import org.apache.sshd.server.auth.pubkey.PublickeyAuthenticator
import org.apache.sshd.sftp.server.SftpSubsystemFactory
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * SftpFileSystem against a real SSH server, Apache MINA's, running in the test. Its password and
 * the keys on both sides are made afresh for each run, so none is ever written down.
 */
class SftpFileSystemTest {
    @get:Rule val folder = TemporaryFolder()

    private val hostKeys = ecKeys()
    private val hostKey = hostKeyOf(hostKeys.public)
    private val clientKeys = ecKeys()
    private val password = UUID.randomUUID().toString()
    private lateinit var sshd: SshServer

    private class OneSecret(val secret: Secret) : Secrets {
        override suspend fun read(serverId: String) = secret

        override suspend fun write(serverId: String, secret: Secret) = Unit

        override suspend fun forget(serverId: String) = Unit
    }

    @Before
    fun startServer() {
        File(folder.root, "notes.txt").writeText("hello")
        File(folder.root, "Books").mkdir()
        sshd =
            SshServer.setUpDefaultServer().apply {
                host = "127.0.0.1"
                port = 0
                keyPairProvider = KeyPairProvider.wrap(hostKeys)
                passwordAuthenticator = PasswordAuthenticator { user, typed, _ ->
                    user == "sam" && typed == password
                }
                publickeyAuthenticator = PublickeyAuthenticator { user, key, _ ->
                    user == "sam" && hostKeyOf(key) == hostKeyOf(clientKeys.public)
                }
                subsystemFactories = listOf(SftpSubsystemFactory())
                fileSystemFactory = VirtualFileSystemFactory(folder.root.toPath())
                start()
            }
    }

    @After
    fun stopServer() {
        sshd.stop(true)
    }

    private fun sftp(
        pinned: String = hostKey.fingerprint,
        secret: Secret = Secret(password = password),
        signIn: Server.SignIn = Server.SignIn.Password,
    ) =
        SftpFileSystem(
            Server(
                id = "home",
                name = "Home",
                kind = Server.Kind.Sftp,
                host = "127.0.0.1",
                port = sshd.port,
                username = "sam",
                signIn = signIn,
                hostKey = pinned,
            ),
            OneSecret(secret),
        )

    /** Lists [path], or does [what] with it, expecting [T] to be thrown. */
    private inline fun <reified T : FileSystemException> refusal(
        files: SftpFileSystem,
        path: String = "/",
        crossinline what: suspend SftpFileSystem.(String) -> Unit = { list(it) },
    ): T = assertThrows(T::class.java) { runBlocking { files.what(path) } }

    @Test
    fun `opens a file to read from anywhere in it, a little or a lot at a time`() {
        val bytes = Random(3).nextBytes(BIG)
        File(folder.root, "Books/big.bin").writeBytes(bytes)
        sftp().use { files ->
            runBlocking { files.open("/Books/big.bin") }
                .use { source ->
                    assertEquals(BIG.toLong(), source.size)
                    assertArrayEquals(bytes.copyOfRange(7, 107), source.bytesAt(7, 100))
                    assertArrayEquals(
                        bytes.copyOfRange(1000, BIG),
                        source.bytesAt(1000, BIG - 1000),
                    )
                }
            refusal<FileSystemException.NotFound>(files, "/Books/gone.epub") { open(it) }
        }
    }

    @Test
    fun `lists a folder once the server's key is the one trusted`() {
        sftp().use { files ->
            val entries = runBlocking { files.list("/") }.associateBy { it.name }

            assertEquals(setOf("notes.txt", "Books"), entries.keys)
            assertEquals(5L, entries.getValue("notes.txt").size)
            assertEquals("/Books", entries.getValue("Books").path)
            assertTrue(entries.getValue("Books").isFolder)
        }
    }

    @Test
    fun `a server seen for the first time is refused, showing its key`() {
        sftp(pinned = "").use { files ->
            val refused = refusal<FileSystemException.HostKeyUnknown>(files)

            assertEquals(hostKey, refused.key)
            assertEquals("ECDSA", refused.key.type)
        }
    }

    @Test
    fun `a key other than the trusted one blocks the connection`() {
        sftp(pinned = "SHA256:somethingElse").use { files ->
            val refused = refusal<FileSystemException.HostKeyChanged>(files)

            assertEquals("SHA256:somethingElse", refused.trusted)
            assertEquals(hostKey, refused.presented)
        }
    }

    @Test
    fun `a wrong password is turned down`() {
        sftp(secret = Secret(password = "not-$password")).use { files ->
            refusal<FileSystemException.AuthFailed>(files)
        }
    }

    @Test
    fun `a folder that isn't there says so`() {
        sftp().use { files -> refusal<FileSystemException.NotFound>(files, "/gone") }
    }

    @Test
    fun `a private key signs in, and a file that isn't one can't be read`() {
        val key = privateKeyText(clientKeys)
        sftp(secret = Secret(privateKey = key), signIn = Server.SignIn.Key).use { files ->
            assertEquals(2, runBlocking { files.list("/") }.size)
        }
        // Its first words, "openssh-key-v1", as base64.
        val garbled = key.replace("b3BlbnNzaC1rZXktdjEA", "AAAA")
        sftp(secret = Secret(privateKey = garbled), signIn = Server.SignIn.Key).use { files ->
            refusal<FileSystemException.BadKey>(files)
        }
    }

    @Test
    fun `a key with a passphrase signs in with it, and not with another`() {
        val passphrase = UUID.randomUUID().toString()
        val key = privateKeyText(clientKeys, passphrase)
        val signIn = Server.SignIn.Key
        sftp(secret = Secret(privateKey = key, passphrase = passphrase), signIn = signIn).use {
            assertEquals(2, runBlocking { it.list("/") }.size)
        }
        sftp(secret = Secret(privateKey = key, passphrase = "not-$passphrase"), signIn = signIn)
            .use { refusal<FileSystemException.BadKey>(it) }
    }

    @Test
    fun `fingerprints read the way ssh-keygen prints them`() {
        // The public key of RFC 8032's first Ed25519 test vector, as SSH sends one.
        val key = Buffer.PlainBuffer().putString("ssh-ed25519").putBytes(RFC_8032_KEY).compactData

        assertEquals(
            HostKey("ED25519", RFC_8032_FINGERPRINT),
            hostKeyOf(Buffer.PlainBuffer(key).readPublicKey()),
        )
    }

    private companion object {
        const val BIG = 300 * 1024
        val RFC_8032_KEY =
            "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"
                .chunked(2)
                .map { it.toInt(16).toByte() }
                .toByteArray()

        /** What `ssh-keygen -lf` prints for that key. */
        const val RFC_8032_FINGERPRINT = "SHA256:bbXpuKG6zhzdmnxq256TlqzFBzRl2f6OOg722cYNbU8"

        fun ecKeys(): KeyPair =
            KeyPairGenerator.getInstance("EC").apply { initialize(256) }.genKeyPair()

        /** [keys] as an OpenSSH private key file says them, locked with [passphrase] if given. */
        fun privateKeyText(keys: KeyPair, passphrase: String? = null): String {
            val lock = passphrase?.let {
                OpenSSHKeyEncryptionContext().apply {
                    password = it
                    cipherName = "AES"
                    cipherMode = "CTR"
                    cipherType = "256"
                }
            }
            val out = ByteArrayOutputStream()
            OpenSSHKeyPairResourceWriter.INSTANCE.writePrivateKey(keys, "test", lock, out)
            return out.toString(Charsets.US_ASCII.name())
        }
    }
}
