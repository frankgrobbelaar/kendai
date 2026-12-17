package io.github.frankgrobbelaar.kendai.files

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.msfscc.fileinformation.FileIdBothDirectoryInformation
import com.hierynomus.msfscc.fileinformation.FileInternalInformation
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ImpersonationLevel
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.protocol.commons.EnumWithValue.EnumUtils
import com.hierynomus.protocol.commons.socket.ProxySocketFactory
import com.hierynomus.protocol.transport.TransportException
import com.hierynomus.security.bc.BCSecurityProvider
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.common.SMBRuntimeException
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.SMB2GuestSigningRequiredException
import com.hierynomus.smbj.session.Session as SmbSession
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.share.File as SmbFile
import com.hierynomus.smbj.share.NamedPipe
import com.hierynomus.smbj.share.PipeShare
import io.github.frankgrobbelaar.kendai.servers.Secrets
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.Closeable
import java.io.IOException
import java.util.EnumSet
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A file system that can say which shares its server has, as SMB's can. */
interface ListsShares {
    /** The disk shares on the server that this login can see, by name. */
    suspend fun shares(): List<String>
}

/**
 * An SMB share (SMB 2 or 3) through smbj, with one connection kept open and reused. Ported from
 * tansu, which writes through it the same way.
 */
class SmbFileSystem(
    private val server: Server,
    private val secrets: Secrets,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : FileSystem, ListsShares, Closeable {

    private val client = newClient()

    /** A connection signed in to the server, with the share open. */
    private class Session(val connection: Connection, val share: DiskShare)

    private val sessions =
        Reconnecting(
            open = ::connect,
            alive = { it.connection.isConnected && it.share.isConnected },
            end = { session -> quietly { session.connection.close(true) } },
        )

    override suspend fun list(path: String): List<Entry> =
        onShare(path) { share ->
            share
                .list(smbPath(path))
                .filter { it.fileName != "." && it.fileName != ".." }
                .map { entryOf(path, it) }
        }

    override suspend fun idOf(path: String): String? =
        onShare(path) { share ->
            val info = share.getFileInformation(smbPath(path), FileInternalInformation::class.java)
            smbFolderIdOf(info.indexNumber)
        }

    override suspend fun open(path: String): Source =
        onShare(path) { share ->
            val file =
                share.openFile(
                    smbPath(path),
                    EnumSet.of(AccessMask.GENERIC_READ),
                    null,
                    SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OPEN,
                    null,
                )
            SmbSource(file)
        }

    override suspend fun find(path: String): Entry? =
        try {
            onShare(path) { share ->
                val info = share.getFileInformation(smbPath(path))
                val folder = info.standardInformation.isDirectory
                Entry(
                    name = nameOf(path),
                    path = path,
                    isFolder = folder,
                    size = if (folder) 0 else info.standardInformation.endOfFile,
                    modified = info.basicInformation.lastWriteTime.toEpochMillis(),
                )
            }
        } catch (_: FileSystemException.NotFound) {
            null
        }

    // Not tried again on a new connection: one made before the old one dropped would be found
    // there, as a name taken.
    override suspend fun create(path: String): Sink =
        openOn(io) {
            onOpenShare(path, writing = true) { share ->
                val file =
                    share.openFile(
                        smbPath(path),
                        EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.FILE_READ_ATTRIBUTES),
                        EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                        EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ),
                        SMB2CreateDisposition.FILE_CREATE,
                        EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
                    )
                SmbSink(file, path)
            }
        }

    // Not tried again on a new connection, as create isn't.
    override suspend fun makeFolder(path: String) =
        onShare(path, writing = true) { share -> share.mkdir(smbPath(path)) }

    override suspend fun rename(from: String, to: String): Boolean =
        onShare(from, writing = true) { share ->
            share
                .open(
                    smbPath(from),
                    EnumSet.of(AccessMask.DELETE, AccessMask.FILE_READ_ATTRIBUTES),
                    null,
                    SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OPEN,
                    null,
                )
                .use { file ->
                    try {
                        file.rename(smbPath(to), false)
                        true
                    } catch (e: SMBApiException) {
                        // A share over more than one disk, which only a copy crosses.
                        if (e.status.name == "STATUS_NOT_SAME_DEVICE") false
                        else throw smbRefusalOf(e, to, server, writing = true)
                    }
                }
        }

    // Tried again on a new connection, as a file deleted already is deleted enough.
    override suspend fun delete(path: String) =
        onShare(path, writing = true, retry = true) { share ->
            try {
                share.rm(smbPath(path))
            } catch (e: SMBApiException) {
                // So is one another has deleted but still has open.
                throw if (e.status.name == DELETE_PENDING) FileSystemException.NotFound(path) else e
            }
        }

    /**
     * Asks the server which shares it has, for when [Server.share] isn't one of them. On a
     * connection of its own, it signs in, asks the srvsvc pipe on IPC$, and hangs up.
     */
    override suspend fun shares(): List<String> =
        withContext(io) {
            // A client of its own: a client lends its open connection to everyone who connects to
            // the same server, and hanging up here would end the others' too.
            newClient().use { own ->
                val session = signIn(own)
                try {
                    askForShares(session)
                } finally {
                    quietly { session.connection.close(true) }
                }
            }
        }

    override fun close() = sessions.close()

    /**
     * Runs [block] on the share, off the main thread, connecting first if need be. A call that
     * [writing] isn't tried again unless it may [retry], and a refusal from a share this login can
     * only read says so.
     */
    private suspend fun <T> onShare(
        path: String,
        writing: Boolean = false,
        retry: Boolean = !writing,
        block: (DiskShare) -> T,
    ): T = withContext(io) { onOpenShare(path, writing, retry, block) }

    /** [onShare], on the thread it's called on: one that's off the main thread already. */
    private suspend fun <T> onOpenShare(
        path: String,
        writing: Boolean = false,
        retry: Boolean = !writing,
        block: (DiskShare) -> T,
    ): T =
        sessions.use(retry) { session ->
            try {
                mapErrors(path, writing) { block(session.share) }
            } catch (e: FileSystemException.AccessDenied) {
                throw if (writing && session.share.readOnly) {
                    FileSystemException.Unwritable(
                        path,
                        FileSystemException.Unwritable.Why.ReadOnly,
                        e,
                    )
                } else {
                    e
                }
            }
        }

    // No socket timeout: smbj treats one as a dead connection, so an idle minute would end it.
    // Each request still has its own, and connecting has its own too, longer than smbj's five
    // seconds, which a server reached through Tailscale can take to answer while it wakes up.
    private fun newClient() =
        SMBClient(
            SmbConfig.builder()
                .withSecurityProvider(BCSecurityProvider())
                .withSocketFactory(ProxySocketFactory(CONNECT_TIMEOUT_MILLIS))
                .withTimeout(ANSWER_TIMEOUT_MILLIS.toLong(), TimeUnit.MILLISECONDS)
                .build()
        )

    private suspend fun connect(): Session {
        val session = signIn(client)
        var connected = false
        try {
            val share = mapErrors("") { openShare(session) }
            connected = true
            return Session(session.connection, share)
        } finally {
            if (!connected) quietly { session.connection.close(true) }
        }
    }

    /** A connection to the server from [client], signed in. It's ended if signing in fails. */
    private suspend fun signIn(client: SMBClient): SmbSession {
        val secret = secretOf(secrets, server)
        val connection = mapErrors("") { client.connect(server.host, server.port) }
        var signedIn = false
        try {
            val login =
                if (server.signIn == Server.SignIn.Guest) AuthenticationContext.guest()
                else AuthenticationContext(server.username, secret.password.toCharArray(), null)
            val session =
                mapErrors("") {
                    try {
                        connection.authenticate(login)
                    } catch (e: SMBApiException) {
                        // Any refusal while signing in is about the login, whatever status it comes
                        // with. A connection lost meanwhile is still the network's.
                        throw FileSystemException.AuthFailed(server.host, e)
                    }
                }
            if (server.letInAsGuest(session.isGuest, session.isAnonymous)) {
                throw FileSystemException.AuthFailed(server.host)
            }
            signedIn = true
            return session
        } finally {
            if (!signedIn) quietly { connection.close(true) }
        }
    }

    private fun openShare(session: SmbSession): DiskShare =
        try {
            session.connectShare(server.share) as? DiskShare
        } catch (_: IllegalArgumentException) {
            // smbj won't take a share name with a backslash in it.
            null
        } ?: throw FileSystemException.ShareMissing(server.share)

    /** Asks the srvsvc pipe on IPC$ for the server's shares: a bind, then NetrShareEnum. */
    private fun askForShares(session: SmbSession): List<String> =
        try {
            mapErrors(IPC) {
                val ipc =
                    session.connectShare(IPC) as? PipeShare
                        ?: throw ShareEnumFailed("$IPC isn't a share of pipes")
                // Hanging up closes the pipe and the share with it, without waiting on the server.
                val pipe =
                    ipc.open(
                        SRVSVC_PIPE,
                        SMB2ImpersonationLevel.Impersonation,
                        EnumSet.of(AccessMask.GENERIC_READ, AccessMask.GENERIC_WRITE),
                        null,
                        EnumSet.of(
                            SMB2ShareAccess.FILE_SHARE_READ,
                            SMB2ShareAccess.FILE_SHARE_WRITE,
                        ),
                        SMB2CreateDisposition.FILE_OPEN,
                        null,
                    )
                Srvsvc.checkBound(pipe.call(Srvsvc.bind()))
                Srvsvc.shares(pipe.call(Srvsvc.shareEnum()))
            }
        } catch (e: ShareEnumFailed) {
            throw if (e.denied) FileSystemException.AccessDenied(IPC)
            else FileSystemException.Unreadable(IPC, e)
        }

    /** Turns smbj's and the network's failures into the ones the UI explains. */
    private inline fun <T> mapErrors(path: String, writing: Boolean = false, block: () -> T): T =
        try {
            block()
        } catch (e: SMBApiException) {
            throw smbRefusalOf(e, path, server, writing)
        } catch (expected: RuntimeException) {
            // smbj's own failures, of whatever kind, not the server answering no.
            throw smbFailureOf(expected, server)
        } catch (e: IOException) {
            throw FileSystemException.Unreachable(server.host, e)
        }

    /** A new file on the share, written on the connection it was made on. */
    private inner class SmbSink(private val file: SmbFile, private val path: String) : Sink {
        private var written = 0L
        private var finished = false

        override fun write(from: ByteArray, at: Int, length: Int) =
            mapErrors(path, writing = true) {
                var done = 0
                while (done < length) {
                    done += file.write(from, written + done, at + done, length - done).toInt()
                }
                written += length
            }

        override fun finish() =
            mapErrors(path, writing = true) {
                file.flush()
                file.close()
                finished = true
            }

        override fun close() {
            if (!finished) quietly { file.closeNoWait() }
        }
    }

    private fun entryOf(parent: String, info: FileIdBothDirectoryInformation): Entry {
        val isFolder = EnumUtils.isSet(info.fileAttributes, FileAttributes.FILE_ATTRIBUTE_DIRECTORY)
        return Entry(
            name = info.fileName,
            path = join(parent, info.fileName),
            isFolder = isFolder,
            size = if (isFolder) 0 else info.endOfFile,
            modified = info.lastWriteTime.toEpochMillis(),
            // Samba lists a link to a folder as the folder, with the folder's own id.
            id = if (isFolder) smbFolderIdOf(info.fileId) else null,
        )
    }

    private companion object {
        /** The share every SMB server has for its named pipes, and the pipe that lists shares. */
        const val IPC = "IPC$"
        const val SRVSVC_PIPE = "srvsvc"

        /** smbj wants share-relative paths with backslashes. */
        fun smbPath(path: String) = path.trim('/').replace('/', '\\')
    }
}

/**
 * Sends [pdu] down the pipe and reads the answer, to its last fragment: a long list of shares can
 * come in several, and the first read may not hold them all.
 */
private fun NamedPipe.call(pdu: ByteArray): ByteArray =
    Srvsvc.answer(transact(pdu), more = { read(it) })

/** Ends a connection without waiting on the server; one that's already gone is ended enough. */
private inline fun quietly(block: () -> Unit) {
    try {
        block()
    } catch (_: IOException) {
        // Gone already.
    } catch (_: RuntimeException) {
        // The server answered the goodbye with an error, or smbj tripped over what's left: gone.
    }
}

/**
 * A file on the share, read where it's asked, on the connection it was opened on. smbj's failures
 * become I/O ones, as a source promises.
 */
private class SmbSource(private val file: SmbFile) : Source {
    override val size: Long = smbIo { file.fileInformation.standardInformation.endOfFile }

    override fun read(position: Long, into: ByteArray, at: Int, length: Int): Int = smbIo {
        file.read(into, position, at, length)
    }

    override fun close() = smbIo { file.close() }
}

/**
 * What [server] saying no to [path] means, for a call that's [writing] or one that isn't. A file
 * another has deleted, but still has open, is as good as gone to a read, while to a change it's a
 * file in use, not a folder gone; [SmbFileSystem.delete] takes it as gone too.
 */
internal fun smbRefusalOf(
    e: SMBApiException,
    path: String,
    server: Server,
    writing: Boolean,
): FileSystemException =
    when (e.status.name) {
        in LOGIN_REFUSED -> FileSystemException.AuthFailed(server.host, e)
        "STATUS_BAD_NETWORK_NAME" -> FileSystemException.ShareMissing(server.share)
        "STATUS_ACCESS_DENIED",
        "STATUS_CANNOT_DELETE" -> FileSystemException.AccessDenied(path)
        in NOT_FOUND -> FileSystemException.NotFound(path)
        DELETE_PENDING ->
            if (writing) FileSystemException.Unwritable(path, smbWhyOf(e.status.name), e)
            else FileSystemException.NotFound(path)
        // The server ended the session or the share: connect again.
        in SESSION_GONE -> FileSystemException.Unreachable(server.host, e)
        else ->
            if (writing) FileSystemException.Unwritable(path, smbWhyOf(e.status.name), e)
            else FileSystemException.Unreadable(path, e)
    }

private val LOGIN_REFUSED =
    setOf(
        "STATUS_LOGON_FAILURE",
        "STATUS_WRONG_PASSWORD",
        "STATUS_ACCOUNT_DISABLED",
        "STATUS_ACCOUNT_RESTRICTION",
        "STATUS_ACCOUNT_LOCKED_OUT",
        "STATUS_ACCOUNT_EXPIRED",
        "STATUS_PASSWORD_EXPIRED",
        "STATUS_PASSWORD_MUST_CHANGE",
    )

private val NOT_FOUND =
    setOf("STATUS_OBJECT_NAME_NOT_FOUND", "STATUS_OBJECT_PATH_NOT_FOUND", "STATUS_NOT_A_DIRECTORY")

/** What the server says of a file another has deleted, but still has open. */
private const val DELETE_PENDING = "STATUS_DELETE_PENDING"

/** Why a server said no to a change, as SMB's status [name] says. */
private fun smbWhyOf(name: String): FileSystemException.Unwritable.Why =
    when (name) {
        "STATUS_OBJECT_NAME_COLLISION" -> FileSystemException.Unwritable.Why.NameTaken
        "STATUS_DISK_FULL",
        "STATUS_QUOTA_EXCEEDED" -> FileSystemException.Unwritable.Why.NoSpace
        "STATUS_MEDIA_WRITE_PROTECTED" -> FileSystemException.Unwritable.Why.ReadOnly
        else -> FileSystemException.Unwritable.Why.Other
    }

/** Whether this login can only read the share, as the server said when it was opened. */
private val DiskShare.readOnly: Boolean
    get() {
        val access = treeConnect.maximalAccess
        return access.isNotEmpty() && access.none { it in WRITES }
    }

/** The rights that let a login change what's on a share. */
private val WRITES =
    setOf(
        AccessMask.GENERIC_ALL,
        AccessMask.GENERIC_WRITE,
        AccessMask.FILE_WRITE_DATA,
        AccessMask.MAXIMUM_ALLOWED,
    )

/** A folder's id from its SMB file id, unless the server gives none, as Samba can for a Mac. */
internal fun smbFolderIdOf(fileId: Long): String? = fileId.takeIf { it != 0L }?.toString()

/**
 * Runs smbj [block] on a file, turning its failures into I/O ones: [ConnectionLost] for the
 * connection's, as when it drops, times out or the server ends the session, and the server saying
 * no about the file itself, as to a lock or a disk error, as any other, as is smbj tripping over
 * itself, as sshj's are.
 */
internal inline fun <T> smbIo(block: () -> T): T =
    try {
        block()
    } catch (e: SMBRuntimeException) {
        throw smbReadFailureOf(e)
    } catch (e: TransportException) {
        throw ConnectionLost("The connection to the server was lost", e)
    } catch (expected: RuntimeException) {
        throw IOException(expected)
    }

/** What smbj's failure [e] means for reading a file: the connection lost, or the file's own. */
internal fun smbReadFailureOf(e: SMBRuntimeException): IOException =
    if (e is SMBApiException && e.status.name !in SESSION_GONE) IOException(e)
    else ConnectionLost("The connection to the server was lost", e)

/** What the server says when it's ended the session or the share. */
private val SESSION_GONE =
    setOf(
        "STATUS_USER_SESSION_DELETED",
        "STATUS_NETWORK_SESSION_EXPIRED",
        "STATUS_NETWORK_NAME_DELETED",
    )

/**
 * What smbj's own failure [e], not the server answering no, means for [server]. A server that signs
 * every connection, as Windows 11's does, can't take a guest: one that came as a guest is turned
 * away, and a login it let in only as one was turned down. Anything else is a dropped connection.
 */
internal fun smbFailureOf(e: RuntimeException, server: Server): FileSystemException =
    when {
        e !is SMB2GuestSigningRequiredException -> FileSystemException.Unreachable(server.host, e)
        server.signIn == Server.SignIn.Guest -> FileSystemException.GuestRefused(server.host, e)
        else -> FileSystemException.AuthFailed(server.host, e)
    }

/**
 * Whether a login that isn't a guest's was let in only as a guest, or anonymously, as Samba lets in
 * a name it doesn't know with `map to guest = bad user`: the login typed wasn't the one accepted.
 */
internal fun Server.letInAsGuest(guest: Boolean, anonymous: Boolean): Boolean =
    signIn != Server.SignIn.Guest && (guest || anonymous)
