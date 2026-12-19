package io.github.frankgrobbelaar.kendai.files

import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.servers.Secret
import io.github.frankgrobbelaar.kendai.servers.Secrets
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.Socket
import java.net.SocketException
import java.nio.file.CopyOption
import java.nio.file.Path
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import javax.net.SocketFactory
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import net.schmizz.sshj.common.Buffer
import org.apache.sshd.common.compression.BuiltinCompressions
import org.apache.sshd.common.config.keys.writer.openssh.OpenSSHKeyEncryptionContext
import org.apache.sshd.common.config.keys.writer.openssh.OpenSSHKeyPairResourceWriter
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory
import org.apache.sshd.common.keyprovider.KeyPairProvider
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.auth.password.PasswordAuthenticator
import org.apache.sshd.server.auth.pubkey.PublickeyAuthenticator
import org.apache.sshd.server.session.ServerSession
import org.apache.sshd.sftp.server.FileHandle
import org.apache.sshd.sftp.server.SftpEventListener
import org.apache.sshd.sftp.server.SftpSubsystemFactory
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    /** How many bytes the server has read out of its files, to send. */
    private val served = AtomicLong()

    /** How many bytes it serves before it drops the connection, once, if it's to. */
    private val dropsAt = AtomicLong(NEVER)

    /** How it drops the connection: it hangs up, unless a test breaks it some other way. */
    @Volatile private var drops: (ServerSession) -> Unit = { it.close(true) }

    /** Whether every move fails, as OpenSSH's do on a disk that can only be read. */
    @Volatile private var movesFail = false

    /** The extensions to SFTP the server was asked for, by name, in turn. */
    private val extensions = CopyOnWriteArrayList<String>()

    private class OneSecret(val secret: Secret) : Secrets {
        override suspend fun read(serverId: String) = secret

        override suspend fun write(serverId: String, secret: Secret) = Unit

        override suspend fun forget(serverId: String) = Unit
    }

    @Before
    fun startServer() {
        File(folder.root, "notes.txt").writeText("hello")
        File(folder.root, "Books").mkdir()
        sshd = server().apply { start() }
    }

    /** The test's SSH server, not started. */
    private fun server(): SshServer =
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
            subsystemFactories =
                listOf(
                    SftpSubsystemFactory().apply {
                        addSftpEventListener(Serving(served, dropsAt, extensions) { drops(it) })
                        addSftpEventListener(Disks { movesFail })
                    }
                )
            fileSystemFactory = VirtualFileSystemFactory(folder.root.toPath())
        }

    @After
    fun stopServer() {
        sshd.stop(true)
    }

    private fun sftp(
        pinned: HostKey? = hostKey,
        secret: Secret = Secret(password = password),
        signIn: Server.SignIn = Server.SignIn.Password,
        sockets: SocketFactory = SocketFactory.getDefault(),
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
                trustedKey = pinned,
            ),
            OneSecret(secret),
            sockets = sockets,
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
    fun `a file read through from its start is asked of the server once`() {
        val bytes = Random(5).nextBytes(WHOLE)
        File(folder.root, "Books/whole.bin").writeBytes(bytes)
        sftp().use { files ->
            val read = runBlocking { files.open("/Books/whole.bin") }.use { readThrough(it) }

            assertArrayEquals(bytes, read)
            assertEquals(WHOLE.toLong(), served.get())
        }
    }

    @Test
    fun `a book fetched from the server is asked of it once`() {
        val bytes = Random(6).nextBytes(WHOLE)
        File(folder.root, "Books/Typee.epub").writeBytes(bytes)
        sftp().use { files ->
            val fetched = FetchedBooks(folder.newFolder("fetched"), files, allocate = { _, _ -> })

            runBlocking { fetched.fetch("/Books/Typee.epub") }
                .use { copy -> assertArrayEquals(bytes, copy.file.readBytes()) }
            assertEquals(WHOLE.toLong(), served.get())
        }
    }

    @Test
    fun `a fetch whose connection drops carries on where it got to on a new one`() {
        val bytes = Random(7).nextBytes(WHOLE)
        File(folder.root, "Books/Omoo.epub").writeBytes(bytes)
        dropsAt.set(MEGABYTE.toLong())
        sftp().use { files ->
            val fetched = FetchedBooks(folder.newFolder("fetched"), files, allocate = { _, _ -> })

            runBlocking { fetched.fetch("/Books/Omoo.epub") }
                .use { copy -> assertArrayEquals(bytes, copy.file.readBytes()) }
            assertEquals(NEVER, dropsAt.get())
            // Only what was on its way as the connection dropped was asked for again.
            assertTrue(served.get() < WHOLE + MEGABYTE)
        }
    }

    @Test
    fun `a fetch whose connection breaks before sshj sees it end carries on on a new one`() {
        val bytes = Random(8).nextBytes(WHOLE)
        File(folder.root, "Books/Mardi.epub").writeBytes(bytes)
        // What kendai sends fails, while what the server sent still comes in: sshj says it's
        // connected until it reads the connection's end.
        val sockets = BreakingSockets()
        drops = { sockets.breakAll() }
        dropsAt.set(MEGABYTE.toLong())
        sftp(sockets = sockets).use { files ->
            val fetched = FetchedBooks(folder.newFolder("fetched"), files, allocate = { _, _ -> })

            runBlocking { fetched.fetch("/Books/Mardi.epub") }
                .use { copy -> assertArrayEquals(bytes, copy.file.readBytes()) }
            assertEquals(NEVER, dropsAt.get())
        }
    }

    @Test
    fun `a connection a read lost is lost to every file on it, and made anew for what's next`() {
        val sockets = BreakingSockets()
        sftp(sockets = sockets).use { files ->
            val (notes, more) = runBlocking { files.open("/notes.txt") to files.open("/notes.txt") }
            sockets.breakAll()

            assertThrows(ConnectionLost::class.java) { notes.read(0, ByteArray(5), 0, 5) }
            // A read that trips over what the lost one left half-written.
            assertThrows(ConnectionLost::class.java) { more.read(0, ByteArray(5), 0, 5) }
            assertEquals(
                setOf("Books", "notes.txt"),
                runBlocking { files.list("/") }.map { it.name }.toSet(),
            )
        }
    }

    @Test
    fun `writes a new file, renames and deletes it, and never writes over another`() {
        val bytes = Random(9).nextBytes(WHOLE)
        sftp().use { files ->
            runBlocking {
                files.create("/Books/new.part").use { sink ->
                    sink.write(bytes, 0, 1000)
                    sink.write(bytes, 1000, WHOLE - 1000)
                    assertEquals(emptyList<String>(), extensions)
                    sink.finish()
                }
                // On the server's disk before it's said to be whole.
                assertEquals(listOf("fsync@openssh.com"), extensions)
                assertEquals(WHOLE.toLong(), files.find("/Books/new.part")?.size)
                assertTrue(files.rename("/Books/new.part", "/Books/new.epub"))
                assertNull(files.find("/Books/new.part"))
            }
            assertArrayEquals(bytes, File(folder.root, "Books/new.epub").readBytes())

            val made = refusal<FileSystemException.Unwritable>(files, "/notes.txt") { create(it) }
            val renamed =
                refusal<FileSystemException.Unwritable>(files, "/Books/new.epub") {
                    rename(it, "/notes.txt")
                }
            assertEquals(FileSystemException.Unwritable.Why.NameTaken, made.why)
            assertEquals(FileSystemException.Unwritable.Why.NameTaken, renamed.why)
            assertEquals("hello", File(folder.root, "notes.txt").readText())

            runBlocking { files.delete("/Books/new.epub") }
            assertFalse(File(folder.root, "Books/new.epub").exists())
            refusal<FileSystemException.NotFound>(files, "/Books/new.epub") { delete(it) }
            assertNull(runBlocking { files.find("/Books/new.epub") })
        }
    }

    @Test
    fun `a move OpenSSH won't make to another of the server's disks is left to a copy`() {
        File(folder.root, OTHER_DISK).mkdir()
        File(folder.root, "Books/Kokoro.epub").writeText("Kokoro")
        sftp().use { files ->
            runBlocking {
                assertFalse(files.rename("/Books/Kokoro.epub", "/$OTHER_DISK/Kokoro.epub"))
                // To another folder on its own disk, it moves.
                assertTrue(files.rename("/Books/Kokoro.epub", "/Kokoro.epub"))
            }

            // Within its folder it crosses no disk, so it failed.
            movesFail = true
            val failed =
                refusal<FileSystemException.Unwritable>(files, "/Kokoro.epub") {
                    rename(it, "/Kokoro (1).epub")
                }
            assertEquals(FileSystemException.Unwritable.Why.FullOrReadOnly, failed.why)
        }
        assertEquals("Kokoro", File(folder.root, "Kokoro.epub").readText())
        assertFalse(File(folder.root, "$OTHER_DISK/Kokoro.epub").exists())
    }

    @Test
    fun `makes a folder, but never where something is`() {
        sftp().use { files ->
            runBlocking { files.makeFolder("/Books/kendai") }
            assertTrue(File(folder.root, "Books/kendai").isDirectory)

            val again =
                refusal<FileSystemException.Unwritable>(files, "/Books/kendai") { makeFolder(it) }
            val onFile =
                refusal<FileSystemException.Unwritable>(files, "/notes.txt") { makeFolder(it) }
            assertEquals(FileSystemException.Unwritable.Why.NameTaken, again.why)
            assertEquals(FileSystemException.Unwritable.Why.NameTaken, onFile.why)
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
        sftp(pinned = null).use { files ->
            val refused = refusal<FileSystemException.HostKeyUnknown>(files)

            assertEquals(hostKey, refused.key)
            assertEquals("ECDSA", refused.key.type)
        }
    }

    @Test
    fun `a key other than the trusted one blocks the connection`() {
        val trusted = HostKey(hostKey.algorithm, "SHA256:somethingElse")
        sftp(pinned = trusted).use { files ->
            val refused = refusal<FileSystemException.HostKeyChanged>(files)

            assertEquals(trusted, refused.trusted)
            assertEquals(hostKey, refused.presented)
        }
    }

    @Test
    fun `a server that adds a newer kind of key is still known by the one trusted`() {
        // An RSA key trusted, then an ECDSA one added beside it, as an upgrade or ssh-keygen -A
        // does: sshj would rather have ECDSA, but asked for the kind trusted, it isn't refused.
        val rsaKeys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair()
        sshd.stop(true)
        sshd =
            server().apply {
                keyPairProvider = KeyPairProvider.wrap(rsaKeys, hostKeys)
                start()
            }

        sftp(pinned = hostKeyOf(rsaKeys.public)).use { files ->
            assertTrue(runBlocking { files.list("/") }.any { it.name == "notes.txt" })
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
    fun `a key file damaged in any way can't be read`() {
        val passphrase = UUID.randomUUID().toString()
        val locked = privateKeyText(clientKeys, passphrase)
        val damaged =
            listOf(
                // A PuTTY key whose version isn't a number.
                """
                PuTTY-User-Key-File-x: ecdsa-sha2-nistp256
                Encryption: none
                Comment: test
                """
                    .trimIndent(),
                // A PuTTY key cut short after its first lines.
                """
                PuTTY-User-Key-File-2: ecdsa-sha2-nistp256
                Encryption: none
                Comment: test
                """
                    .trimIndent(),
                // OpenSSH keys locked in ways sshj doesn't know.
                rewritten(locked, from = "bcrypt", to = "scrypt"),
                rewritten(locked, from = "aes256-ctr", to = "aes256-xyz"),
            )
        for (key in damaged) {
            val secret = Secret(privateKey = key, passphrase = passphrase)
            sftp(secret = secret, signIn = Server.SignIn.Key).use { files ->
                refusal<FileSystemException.BadKey>(files)
            }
        }
    }

    @Test
    fun `a key that signs only with a security key is one kendai can't use`() {
        sftp(secret = Secret(privateKey = securityKeyText()), signIn = Server.SignIn.Key).use {
            refusal<FileSystemException.SecurityKeyNeeded>(it)
        }
    }

    @Test
    fun `a server with no way of connecting in common says so, rather than out of reach`() {
        sshd.stop(true)
        // sshj doesn't compress, so it has nothing in common with a server that only will.
        sshd =
            server().apply {
                compressionFactories = listOf(BuiltinCompressions.zlib)
                start()
            }

        sftp().use { refusal<FileSystemException.Incompatible>(it) }
    }

    @Test
    fun `fingerprints read the way ssh-keygen prints them`() {
        // The public key of RFC 8032's first Ed25519 test vector, as SSH sends one.
        val key = Buffer.PlainBuffer().putString("ssh-ed25519").putBytes(RFC_8032_KEY).compactData

        assertEquals(
            HostKey("ssh-ed25519", RFC_8032_FINGERPRINT),
            hostKeyOf(Buffer.PlainBuffer(key).readPublicKey()),
        )
    }

    /**
     * Counts the bytes the server reads out of its files into [served], to send, and drops the
     * connection, as [drop] does, once they reach [dropsAt]. The [extensions] it's asked for are
     * noted.
     */
    /**
     * Fails moves as OpenSSH does, saying no more than that they failed: one into or out of the
     * folder [OTHER_DISK], as if it were on another of the server's disks, and every one if [all].
     */
    private class Disks(private val all: () -> Boolean) : SftpEventListener {
        override fun moving(
            session: ServerSession,
            srcPath: Path,
            dstPath: Path,
            opts: Collection<CopyOption>,
        ) {
            if (all() || onOtherDisk(srcPath) != onOtherDisk(dstPath)) throw IOException("Failure")
        }

        private fun onOtherDisk(path: Path) = path.parent?.fileName?.toString() == OTHER_DISK
    }

    private class Serving(
        private val served: AtomicLong,
        private val dropsAt: AtomicLong,
        private val extensions: MutableList<String>,
        private val drop: (ServerSession) -> Unit,
    ) : SftpEventListener {
        override fun receivedExtension(session: ServerSession, extension: String, id: Int) {
            extensions += extension
        }

        override fun read(
            session: ServerSession,
            remoteHandle: String,
            localHandle: FileHandle,
            offset: Long,
            data: ByteArray,
            dataOffset: Int,
            dataLen: Int,
            readLen: Int,
            thrown: Throwable?,
        ) {
            // Less than none at the file's end.
            if (readLen > 0) served.addAndGet(readLen.toLong())
            val drop = dropsAt.get()
            val at = dropsAt.get()
            if (at != NEVER && served.get() >= at && dropsAt.compareAndSet(at, NEVER)) {
                drop(session)
            }
        }
    }

    /**
     * Makes sockets as the system does, whose writes [breakAll] makes fail, as a connection's do
     * once the server's gone, while what was on its way still comes in.
     */
    private class BreakingSockets : SocketFactory() {
        private val made = CopyOnWriteArrayList<BreakingSocket>()

        /** Breaks the sockets made so far; the next ones are whole. */
        fun breakAll() = made.forEach { it.broken = true }

        override fun createSocket(): Socket = BreakingSocket().also { made += it }

        // sshj makes its sockets unconnected, and connects them itself.
        override fun createSocket(host: String?, port: Int): Socket = unconnectedOnly()

        override fun createSocket(host: InetAddress?, port: Int): Socket = unconnectedOnly()

        override fun createSocket(
            host: String?,
            port: Int,
            localHost: InetAddress?,
            localPort: Int,
        ): Socket = unconnectedOnly()

        override fun createSocket(
            address: InetAddress?,
            port: Int,
            localAddress: InetAddress?,
            localPort: Int,
        ): Socket = unconnectedOnly()

        private fun unconnectedOnly(): Nothing =
            throw UnsupportedOperationException("Only unconnected sockets are made")
    }

    /** A socket whose writes fail once it's [broken]. */
    private class BreakingSocket : Socket() {
        @Volatile var broken = false

        override fun getOutputStream(): OutputStream {
            val sending = super.getOutputStream()
            return object : FilterOutputStream(sending) {
                override fun write(b: Int) {
                    checkWhole()
                    out.write(b)
                }

                override fun write(b: ByteArray, off: Int, len: Int) {
                    checkWhole()
                    out.write(b, off, len)
                }
            }
        }

        private fun checkWhole() {
            if (broken) throw SocketException("Broken pipe")
        }
    }

    private companion object {
        const val BIG = 300 * 1024
        const val NEVER = -1L

        /** A folder on the server as if on another of its disks. */
        const val OTHER_DISK = "Archive"
        const val MEGABYTE = 1024 * 1024

        /** Three megabytes and a little, so the last piece the server sends is a short one. */
        const val WHOLE = 3 * MEGABYTE + 1000
        val RFC_8032_KEY =
            "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"
                .chunked(2)
                .map { it.toInt(16).toByte() }
                .toByteArray()

        /** What `ssh-keygen -lf` prints for that key. */
        const val RFC_8032_FINGERPRINT = "SHA256:bbXpuKG6zhzdmnxq256TlqzFBzRl2f6OOg722cYNbU8"

        /** All of [source], read through as a stream a megabyte at a time, as a book's fetched. */
        fun readThrough(source: Source): ByteArray =
            source.inputStream().use { input ->
                val buffer = ByteArray(MEGABYTE)
                val out = ByteArrayOutputStream()
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    out.write(buffer, 0, count)
                }
                out.toByteArray()
            }

        fun ecKeys(): KeyPair =
            KeyPairGenerator.getInstance("EC").apply { initialize(256) }.genKeyPair()

        /** [key], an OpenSSH private key file, with [from] in it changed to [to], as long. */
        fun rewritten(key: String, from: String, to: String): String {
            val lines = key.lines().filter { it.isNotBlank() }
            val body = Base64.getMimeDecoder().decode(lines.drop(1).dropLast(1).joinToString(""))
            val text = String(body, Charsets.ISO_8859_1)
            check(from in text && from.length == to.length)
            val changed = text.replace(from, to).toByteArray(Charsets.ISO_8859_1)
            return keyFile(changed)
        }

        /** An OpenSSH private key file holding [body]. */
        fun keyFile(body: ByteArray): String =
            (listOf("-----BEGIN OPENSSH PRIVATE KEY-----") +
                    Base64.getEncoder().encodeToString(body).chunked(KEY_LINE) +
                    "-----END OPENSSH PRIVATE KEY-----")
                .joinToString("\n", postfix = "\n")

        /**
         * An Ed25519 key kept on a security key, as `ssh-keygen -t ed25519-sk` writes one: the file
         * holds only a handle, and the key itself never leaves the security key.
         */
        fun securityKeyText(): String {
            val type = "sk-ssh-ed25519@openssh.com"
            val public =
                Buffer.PlainBuffer().putString(type).putBytes(RFC_8032_KEY).putString("ssh:")
            val private =
                Buffer.PlainBuffer()
                    .putUInt32(CHECK)
                    .putUInt32(CHECK)
                    .putString(type)
                    .putBytes(RFC_8032_KEY)
                    .putString("ssh:")
                    .putByte(1)
                    .putBytes(Random(8).nextBytes(KEY_HANDLE))
                    .putString("")
                    .putString("test")
            var pad = 1
            while (private.available() % PAD_TO != 0) private.putByte((pad++).toByte())
            val file =
                Buffer.PlainBuffer()
                    .putRawBytes("openssh-key-v1\u0000".toByteArray(Charsets.US_ASCII))
                    .putString("none")
                    .putString("none")
                    .putString("")
                    .putUInt32(1L)
                    .putBytes(public.compactData)
                    .putBytes(private.compactData)
            return keyFile(file.compactData)
        }

        const val KEY_LINE = 70
        const val CHECK = 0x5eed_5eedL
        const val KEY_HANDLE = 64
        const val PAD_TO = 8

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
