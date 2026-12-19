package io.github.frankgrobbelaar.kendai.files

import com.hierynomus.sshj.userauth.fido.SecurityKeyPrivateKey
import io.github.frankgrobbelaar.kendai.servers.Secret
import io.github.frankgrobbelaar.kendai.servers.Secrets
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.security.PublicKey
import java.util.Base64
import java.util.EnumSet
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.SocketFactory
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.schmizz.sshj.DefaultConfig
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.common.DisconnectReason
import net.schmizz.sshj.common.KeyType
import net.schmizz.sshj.common.SSHException
import net.schmizz.sshj.sftp.FileAttributes
import net.schmizz.sshj.sftp.FileMode
import net.schmizz.sshj.sftp.OpenMode
import net.schmizz.sshj.sftp.PacketType
import net.schmizz.sshj.sftp.RemoteFile
import net.schmizz.sshj.sftp.RemoteResourceInfo
import net.schmizz.sshj.sftp.Request
import net.schmizz.sshj.sftp.Response
import net.schmizz.sshj.sftp.SFTPClient
import net.schmizz.sshj.sftp.SFTPEngine
import net.schmizz.sshj.sftp.SFTPException
import net.schmizz.sshj.transport.TransportException
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import net.schmizz.sshj.userauth.UserAuthException
import net.schmizz.sshj.userauth.keyprovider.KeyProvider
import net.schmizz.sshj.userauth.password.PasswordUtils

/**
 * An SFTP server through sshj, with one SSH connection kept open and reused. The server's key must
 * match the one trusted when it was added; a server never seen before is refused until its key is
 * trusted. Ported from tansu, which writes through it the same way.
 *
 * @param sockets makes the connections' sockets: the system's, or a test's that breaks them.
 */
class SftpFileSystem(
    private val server: Server,
    private val secrets: Secrets,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val sockets: SocketFactory = SocketFactory.getDefault(),
) : FileSystem, Closeable {

    /** An SSH connection, signed in, with its SFTP channel open. */
    private class Session(val ssh: SSHClient, val sftp: SFTPClient) {
        /**
         * Whether a file's request on it was lost. sshj can't say: a request that broke as it was
         * sent leaves the channel half-written, while sshj says it's connected until it reads the
         * connection's end.
         */
        val lost = AtomicBoolean()
    }

    private val sessions =
        Reconnecting(
            open = { connect(secretOf(secrets, server)) },
            alive = { !it.lost.get() && it.ssh.isConnected && it.ssh.isAuthenticated },
            end = ::hangUp,
        )

    override suspend fun list(path: String): List<Entry> =
        withContext(io) {
            sessions.use { session ->
                mapErrors(path) { session.sftp.ls(path).mapNotNull { entryOf(it, session.sftp) } }
            }
        }

    /** The folder's real path, with every link on the way followed. */
    override suspend fun idOf(path: String): String =
        withContext(io) {
            sessions.use { session -> mapErrors(path) { session.sftp.canonicalize(path) } }
        }

    override suspend fun open(path: String): Source =
        withContext(io) {
            sessions.use { session ->
                mapErrors(path) { SftpSource(session.sftp.open(path), session.lost) }
            }
        }

    override suspend fun find(path: String): Entry? =
        withContext(io) {
            sessions.use { session ->
                mapErrors(path) {
                    session.sftp.statExistence(path)?.let {
                        sftpEntry(nameOf(path), path, it, null)
                    }
                }
            }
        }

    // Not tried again on a new connection: one made before the old one dropped would be found
    // there, as a name taken.
    override suspend fun create(path: String): Sink =
        openOn(io) {
            sessions.use(retry = false) { session ->
                mapErrors(path, writing = true) {
                    val engine = session.sftp.sftpEngine
                    val handle = taking(path, session.sftp) { newFile(engine, path) }
                    SftpSink(RemoteFile(engine, path, handle), handle, session, path)
                }
            }
        }

    // Not tried again on a new connection, as create isn't.
    override suspend fun makeFolder(path: String) =
        withContext(io) {
            sessions.use(retry = false) { session ->
                mapErrors(path, writing = true) {
                    taking(path, session.sftp) { session.sftp.mkdir(path) }
                }
            }
        }

    // OpenSSH can't move a file to another of the server's disks, and says no more than that it
    // failed: a move to another folder that fails so is left to a copy, as SMB's to another disk
    // is. One to a folder that can't be written in then fails as the copy's made.
    override suspend fun rename(from: String, to: String): Boolean =
        withContext(io) {
            sessions.use(retry = false) { session ->
                mapErrors(from, writing = true) {
                    try {
                        taking(to, session.sftp) { session.sftp.rename(from, to) }
                        true
                    } catch (e: SFTPException) {
                        val anotherDisk =
                            e.statusCode == Response.StatusCode.FAILURE &&
                                parentOf(from) != parentOf(to)
                        if (!anotherDisk) throw e
                        false
                    }
                }
            }
        }

    // Tried again on a new connection, as a file deleted already is deleted enough.
    override suspend fun delete(path: String) =
        withContext(io) {
            sessions.use { session -> mapErrors(path, writing = true) { session.sftp.rm(path) } }
        }

    override fun close() = sessions.close()

    /**
     * Runs [block], which makes something at [path], saying the name's taken if it fails because
     * something's there: OpenSSH says no more than that it failed.
     */
    private inline fun <T> taking(path: String, sftp: SFTPClient, block: () -> T): T =
        try {
            block()
        } catch (e: SFTPException) {
            val maybeTaken =
                e.statusCode == Response.StatusCode.FAILURE ||
                    e.statusCode == Response.StatusCode.FILE_ALREADY_EXISTS
            if (maybeTaken && sftp.statExistence(path) != null) {
                throw FileSystemException.Unwritable(
                    path,
                    FileSystemException.Unwritable.Why.NameTaken,
                    e,
                )
            }
            throw e
        }

    /**
     * Opens a new file at [path] to write, failing if something's there: its handle, which sshj
     * keeps to itself once it's opened, as [SFTPClient.open] does, and fsync needs.
     */
    private fun newFile(engine: SFTPEngine, path: String): ByteArray {
        val modes = EnumSet.of(OpenMode.WRITE, OpenMode.CREAT, OpenMode.EXCL)
        val request =
            engine
                .newRequest(PacketType.OPEN)
                .putString(path, engine.subsystem.remoteCharset)
                .putUInt32(OpenMode.toMask(modes).toLong())
                .putFileAttributes(FileAttributes.EMPTY)
        return answerTo(engine, request).ensurePacketTypeIs(PacketType.HANDLE).readBytes()
    }

    private fun connect(secret: Secret): Session {
        val verifier = PinnedKey(server.trustedKey)
        val client =
            SSHClient(DefaultConfig()).apply {
                socketFactory = sockets
                connectTimeout = CONNECT_TIMEOUT_MILLIS
                timeout = ANSWER_TIMEOUT_MILLIS
                // The key exchange and each request wait this long too.
                transport.timeoutMs = ANSWER_TIMEOUT_MILLIS
                connection.timeoutMs = ANSWER_TIMEOUT_MILLIS
                addHostKeyVerifier(verifier)
            }
        var connected = false
        try {
            mapErrors("") {
                try {
                    client.connect(server.host, server.port)
                } catch (e: IOException) {
                    verifier.refusal()?.let { throw it }
                    throw e
                }
                signIn(client, secret)
            }
            val sftp =
                mapErrors("") {
                    client.newSFTPClient().apply { sftpEngine.timeoutMs = ANSWER_TIMEOUT_MILLIS }
                }
            connected = true
            return Session(client, sftp)
        } finally {
            if (!connected) quietly { client.disconnect() }
        }
    }

    /**
     * Hangs up without waiting on the server: the SFTP channel ends with the connection, where
     * closing it first would wait out a silent server's whole timeout.
     */
    private fun hangUp(session: Session) {
        quietly { session.ssh.disconnect() }
    }

    private fun signIn(client: SSHClient, secret: Secret) {
        when (server.signIn) {
            Server.SignIn.Key -> client.authPublickey(server.username, keyOf(client, secret))
            else -> client.authPassword(server.username, secret.password)
        }
    }

    /** The private key, read now so a bad file or passphrase is told apart from a refusal. */
    private fun keyOf(client: SSHClient, secret: Secret): KeyProvider {
        val passphrase =
            secret.passphrase
                .takeIf { it.isNotEmpty() }
                ?.let { PasswordUtils.createOneOff(it.toCharArray()) }
        val key = readingKey {
            client.loadKeys(secret.privateKey, null, passphrase).also { it.private }
        }
        // A key kept on a security key signs only with it plugged in, which kendai can't ask for.
        if (key.private is SecurityKeyPrivateKey) throw FileSystemException.SecurityKeyNeeded()
        return key
    }

    /**
     * Turns sshj's and the network's failures into the ones the UI explains, for a call that's
     * [writing] or one that isn't.
     */
    private inline fun <T> mapErrors(path: String, writing: Boolean = false, block: () -> T): T =
        try {
            block()
        } catch (e: UserAuthException) {
            throw FileSystemException.AuthFailed(server.host, e)
        } catch (e: SFTPException) {
            throw when (e.statusCode) {
                Response.StatusCode.PERMISSION_DENIED -> FileSystemException.AccessDenied(path)
                Response.StatusCode.NO_SUCH_FILE,
                Response.StatusCode.NO_SUCH_PATH -> FileSystemException.NotFound(path)
                in CONNECTION_GONE -> FileSystemException.Unreachable(server.host, e)
                else ->
                    if (writing) FileSystemException.Unwritable(path, sftpWhyOf(e.statusCode), e)
                    else FileSystemException.Unreadable(path, e)
            }
        } catch (e: TransportException) {
            throw if (noneInCommon(e)) FileSystemException.Incompatible(server.host, e)
            else FileSystemException.Unreachable(server.host, e)
        } catch (e: IOException) {
            throw FileSystemException.Unreachable(server.host, e)
        } catch (expected: RuntimeException) {
            // sshj's own failures, not the server answering no: a broken connection, as when a
            // request trips over one that broke as it was sent, which sshj leaves half-written.
            throw FileSystemException.Unreachable(server.host, expected)
        }

    /** An entry for [info]. A link shows as what it points to, so that's looked up. */
    private fun entryOf(info: RemoteResourceInfo, sftp: SFTPClient): Entry? =
        sftpEntryOf(info.name, info.path, info.attributes, sftp::statExistence, sftp::canonicalize)

    /**
     * A new file on the server, known by its [handle], written on the [session] it was made on, its
     * writes sent without waiting for each to be answered. A write that loses the connection marks
     * it lost.
     */
    private inner class SftpSink(
        private val file: RemoteFile,
        private val handle: ByteArray,
        private val session: Session,
        private val path: String,
    ) : Sink {
        private val out = file.RemoteFileOutputStream(0, UNCONFIRMED_WRITES)
        private var finished = false

        override fun write(from: ByteArray, at: Int, length: Int) = onFile {
            var done = 0
            while (done < length) {
                // One request each, no bigger than a server takes.
                val piece = minOf(WRITE_BYTES, length - done)
                out.write(from, at + done, piece)
                done += piece
            }
        }

        override fun finish() = onFile {
            // Every write answered, and on the server's disk where it can say so, before the
            // file's closed: OpenSSH says so with its fsync.
            out.flush()
            val engine = session.sftp.sftpEngine
            if (engine.supportsServerExtension("fsync", "openssh.com")) {
                val fsync = engine.newExtendedRequest("fsync@openssh.com").putString(handle)
                answerTo(engine, fsync).ensureStatusPacketIsOK()
            }
            file.close()
            finished = true
        }

        override fun close() {
            if (!finished && !session.lost.get()) quietly { file.close() }
        }

        private inline fun <T> onFile(block: () -> T): T =
            try {
                mapErrors(path, writing = true, block)
            } catch (e: FileSystemException.Unreachable) {
                session.lost.set(true)
                throw e
            }
    }

    private companion object {
        /** What one write request carries. */
        const val WRITE_BYTES = 32 * 1024
        const val UNCONFIRMED_WRITES = 16
    }
}

/** The server's answer to [request], waited for as long as any. */
private fun answerTo(engine: SFTPEngine, request: Request): Response =
    engine.request(request).retrieve(engine.timeoutMs.toLong(), TimeUnit.MILLISECONDS)

/**
 * Why a server said no to a change, as SFTP's status [code] says. OpenSSH speaks SFTP's third
 * version, which has no word for a disk full or one that can only be read, so it says only that it
 * failed; a name taken, which it says so too, is looked up before this.
 */
internal fun sftpWhyOf(code: Response.StatusCode): FileSystemException.Unwritable.Why =
    when (code) {
        Response.StatusCode.FILE_ALREADY_EXISTS -> FileSystemException.Unwritable.Why.NameTaken
        Response.StatusCode.NO_SPACE_ON_FILESYSTEM,
        Response.StatusCode.QUOTA_EXCEEDED -> FileSystemException.Unwritable.Why.NoSpace
        Response.StatusCode.WRITE_PROTECT -> FileSystemException.Unwritable.Why.ReadOnly
        Response.StatusCode.FAILURE -> FileSystemException.Unwritable.Why.FullOrReadOnly
        else -> FileSystemException.Unwritable.Why.Other
    }

/**
 * The entry for the file listed as [name] at [path] with [listed] attributes. A link is what it
 * leads to, as [stat] says: one to a folder is known by its real path, as [realPath] says, so a
 * walk can tell a folder it's been through, and one that leads nowhere, or that kendai may not
 * follow, is left out rather than failing the folder it's in.
 */
internal fun sftpEntryOf(
    name: String,
    path: String,
    listed: FileAttributes,
    stat: (String) -> FileAttributes?,
    realPath: (String) -> String,
): Entry? {
    if (listed.type != FileMode.Type.SYMLINK) return sftpEntry(name, path, listed, id = null)
    return try {
        val target = stat(path) ?: return null
        val id = if (target.type == FileMode.Type.DIRECTORY) realPath(path) else null
        sftpEntry(name, path, target, id)
    } catch (e: SFTPException) {
        if (e.statusCode in CONNECTION_GONE) throw e
        null
    }
}

private fun sftpEntry(name: String, path: String, attributes: FileAttributes, id: String?): Entry {
    val isFolder = attributes.type == FileMode.Type.DIRECTORY
    return Entry(
        name = name,
        path = path,
        isFolder = isFolder,
        size = if (isFolder) 0 else attributes.size,
        modified = attributes.mtime * MILLIS_PER_SECOND,
        id = id,
    )
}

private const val MILLIS_PER_SECOND = 1000L

/** What [read] gives of a private key file, any way it fails meaning the key can't be read. */
private inline fun <T> readingKey(read: () -> T): T =
    try {
        read()
    } catch (e: IOException) {
        throw FileSystemException.BadKey(e)
    } catch (expected: RuntimeException) {
        // sshj's readers trip over a damaged file in all sorts of ways, from a number that isn't
        // one to a cipher they don't know: whichever, the key can't be read.
        throw FileSystemException.BadKey(expected)
    }

/**
 * Whether [e] is kendai and the server finding no way of connecting in common: no key exchange,
 * cipher or the like that both take. Whichever side sees it first says so.
 */
private fun noneInCommon(e: TransportException): Boolean =
    e.disconnectReason == DisconnectReason.KEY_EXCHANGE_FAILED ||
        // sshj's words when its list and the server's have nothing in common.
        e.message.orEmpty().startsWith("Unable to reach a settlement")

/**
 * Ends what's left of a connection; one that's already gone is ended enough, however sshj trips
 * over what it left behind.
 */
private inline fun quietly(block: () -> Unit) {
    try {
        block()
    } catch (_: IOException) {
        // Gone already.
    } catch (_: RuntimeException) {
        // Gone already.
    }
}

/** Accepts only the trusted key, remembering what was presented so a refusal can say why. */
private class PinnedKey(private val pinned: HostKey?) : HostKeyVerifier {
    private var presented: HostKey? = null

    override fun verify(hostname: String, port: Int, key: PublicKey): Boolean {
        val seen = hostKeyOf(key).also { presented = it }
        return seen.fingerprint == pinned?.fingerprint
    }

    /**
     * The trusted key's kind, which sshj then asks the server for first, as OpenSSH does for a host
     * in known_hosts: a server that adds a newer kind of key beside it still sends the one trusted.
     * sshj takes `ssh-rsa` to mean all of RSA's signatures.
     */
    override fun findExistingAlgorithms(hostname: String, port: Int): List<String> =
        listOfNotNull(pinned?.algorithm)

    /** Why the server's key was refused, when it was. */
    fun refusal(): FileSystemException? {
        val seen = presented ?: return null
        return when {
            pinned == null -> FileSystemException.HostKeyUnknown(seen)
            seen.fingerprint != pinned.fingerprint ->
                FileSystemException.HostKeyChanged(pinned, seen)
            else -> null
        }
    }
}

/** A key's algorithm and its SHA-256 fingerprint, as `ssh-keygen -lf` shows it. */
fun hostKeyOf(key: PublicKey): HostKey {
    val blob = Buffer.PlainBuffer().putPublicKey(key).compactData
    val digest = MessageDigest.getInstance("SHA-256").digest(blob)
    return HostKey(
        algorithm = KeyType.fromKey(key).toString(),
        fingerprint = "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(digest),
    )
}

/**
 * Runs sshj [block] on a file, turning its failures into I/O ones: [ConnectionLost] for the
 * connection's, as when it drops or a request times out, and sshj's own runtime failures, such as a
 * read it lost track of, as any other, unless the connection was [lost] already: then the request
 * tripped over what the lost one left half-written.
 */
internal inline fun <T> sftpIo(lost: () -> Boolean = { false }, block: () -> T): T =
    try {
        block()
    } catch (e: SFTPException) {
        throw sftpReadFailureOf(e)
    } catch (e: SSHException) {
        // A channel closed, a broken transport, or a connection reset or aborted, as when the
        // phone moves from Wi-Fi to mobile data, which sshj says again for every request after.
        throw ConnectionLost("The connection to the server was lost", e)
    } catch (expected: RuntimeException) {
        throw if (lost()) ConnectionLost("The connection to the server was lost", expected)
        else IOException(expected)
    }

/** What sshj's failure [e] means for reading a file: the connection lost, or the file's own. */
internal fun sftpReadFailureOf(e: SFTPException): IOException =
    if (e.statusCode in CONNECTION_GONE) ConnectionLost("The connection to the server was lost", e)
    else e

/** sshj's words for a request that timed out, or a channel that closed. */
private val CONNECTION_GONE =
    setOf(
        Response.StatusCode.UNKNOWN,
        Response.StatusCode.NO_CONNECTION,
        Response.StatusCode.CONNECITON_LOST,
    )

/**
 * A file on the server, read where it's asked, on the connection it was opened on. A request that
 * loses the connection marks it [lost], so it isn't used again.
 */
private class SftpSource(private val file: RemoteFile, private val lost: AtomicBoolean) : Source {
    override val size: Long = io { file.length() }

    override fun read(position: Long, into: ByteArray, at: Int, length: Int): Int = io {
        if (length <= PACKET_BYTES) {
            file.read(position, into, at, length)
        } else {
            // A long read asks for all its packets at once, not one round trip after another.
            file.ReadAheadRemoteFileInputStream(UNCONFIRMED_READS, position, length.toLong()).use {
                input ->
                var done = 0
                while (done < length) {
                    val read = input.read(into, at + done, length - done)
                    if (read < 0) break
                    done += read
                }
                if (done == 0) -1 else done
            }
        }
    }

    override fun inputStream(start: Long): InputStream =
        Input(file.ReadAheadRemoteFileInputStream(UNCONFIRMED_READS, start))

    override fun close() = io { file.close() }

    /** Runs sshj [block] as [sftpIo] does, marking the connection [lost] if it was. */
    private inline fun <T> io(block: () -> T): T =
        try {
            sftpIo(lost::get, block)
        } catch (e: ConnectionLost) {
            lost.set(true)
            throw e
        }

    /**
     * The file read through in turn, its next pieces asked for before they're read, so the server
     * keeps sending: to its end, as sshj stops only there, past what's read by the pieces in
     * flight. sshj asks for each piece as much as is read at once, and drops all those in flight
     * when the server sends one short, so it's read a packet at a time, which a server sends whole.
     */
    private inner class Input(private val ahead: InputStream) : InputStream() {
        override fun read(): Int = io { ahead.read() }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = io {
            ahead.read(buffer, offset, minOf(length, PACKET_BYTES))
        }
    }

    private companion object {
        /** What sshj asks for in one request. */
        const val PACKET_BYTES = 32 * 1024
        const val UNCONFIRMED_READS = 16
    }
}
