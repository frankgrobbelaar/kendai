package io.github.frankgrobbelaar.kendai.files

import io.github.frankgrobbelaar.kendai.servers.Secret
import io.github.frankgrobbelaar.kendai.servers.SecretLost
import io.github.frankgrobbelaar.kendai.servers.Secrets
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.Closeable
import java.net.ConnectException
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** A file or folder, as a file system lists it. */
data class Entry(
    val name: String,
    val path: String,
    val isFolder: Boolean,
    val size: Long,
    /** When it last changed, in milliseconds since the epoch. */
    val modified: Long,
    /** What identifies a folder however it's reached, as [FileSystem.idOf] says, if it's known. */
    val id: String? = null,
)

/**
 * Where books live: the device's storage, or an SMB or SFTP server. The library finds books through
 * it, and jobs change their files through it; nothing above them touches files directly. Every call
 * fails with a [FileSystemException].
 */
interface FileSystem {
    /** What's in the folder at [path]. */
    suspend fun list(path: String): List<Entry>

    /**
     * What identifies the folder at [path] the same however it's reached, as through a link, or
     * null if this file system can't say: an SMB server's file id, or an SFTP server's real path.
     */
    suspend fun idOf(path: String): String? = null

    /** Opens the file at [path], to read from anywhere in it. The caller closes it. */
    suspend fun open(path: String): Source

    /** The file or folder at [path], as its folder would list it, or null if nothing's there. */
    suspend fun find(path: String): Entry?

    /**
     * Makes a new file at [path], to write from its start. The caller closes it. Like every change
     * here, it never replaces anything: if something's at [path] already, it fails, saying the name
     * is taken.
     */
    suspend fun create(path: String): Sink

    /**
     * Makes a new, empty folder at [path], in a folder that's there. Like [create], it fails if
     * something's at [path] already, saying the name is taken.
     */
    suspend fun makeFolder(path: String)

    /**
     * Gives the file at [from] the path [to], in its folder or another: true once it has, or false
     * if [to] is on another volume, which only a copy reaches.
     */
    suspend fun rename(from: String, to: String): Boolean

    /** Deletes the file at [path], for good. */
    suspend fun delete(path: String)
}

/**
 * A new file, written from its start: on the device, or on a server, where each write may cross the
 * network. Writes block, so they're made off the main thread, and fail with a
 * [FileSystemException].
 */
interface Sink : Closeable {
    /** Writes [length] bytes of [from], from [at] on, after what's written so far. */
    fun write(from: ByteArray, at: Int, length: Int)

    /**
     * Makes sure what's written is stored, on the device's disk or by the server, and closes it.
     */
    fun finish()

    /** Lets go of the file, finished or not, without failing: an unfinished one may be partial. */
    override fun close()
}

/** What went wrong reaching a file or folder, in terms the UI can put into words. */
sealed class FileSystemException(message: String, cause: Throwable? = null) :
    Exception(message, cause) {
    /** Kendai isn't allowed in: no All files access, or a folder kept closed. */
    class AccessDenied(path: String) : FileSystemException("No access to $path")

    /** Nothing at that path. */
    class NotFound(val path: String) : FileSystemException("Nothing at $path")

    /** It's there, but couldn't be read. */
    class Unreadable(path: String, cause: Throwable? = null) :
        FileSystemException("Couldn't read $path", cause)

    /** It couldn't be written, renamed or deleted, for the reason [why]. */
    class Unwritable(val path: String, val why: Why, cause: Throwable? = null) :
        FileSystemException("Couldn't change $path: $why", cause) {
        enum class Why {
            /** Something's at that path already, which kendai never replaces. */
            NameTaken,
            /** The device or the server is full. */
            NoSpace,
            /** It can only be read: an SD card locked, or a share or server made read-only. */
            ReadOnly,
            /**
             * The server said no more than that it failed, as OpenSSH does for a disk that's full
             * or can only be read.
             */
            FullOrReadOnly,
            /** A name the storage won't take, a file in use, or a server saying no, not why. */
            Other,
        }
    }

    /** The server didn't answer: wrong name, switched off, or Tailscale is off. */
    class Unreachable(val host: String, cause: Throwable? = null) :
        FileSystemException("Can't reach $host", cause) {
        /** What the network said about it, as far as it said anything. */
        val why: Why = whyOf(cause)

        enum class Why {
            /** Nothing came back in time: switched off, asleep, or out of reach. */
            NoAnswer,
            /** No server has that name: mistyped, or a Tailscale name with Tailscale off. */
            UnknownName,
            /** The server is there, but nothing on it takes connections on that port. */
            Refused,
        }
    }

    /** The server turned the username, password or key down. */
    class AuthFailed(val host: String, cause: Throwable? = null) :
        FileSystemException("$host turned the login down", cause)

    /** The private key can't be read: not a key, or the passphrase is wrong. */
    class BadKey(cause: Throwable? = null) : FileSystemException("Unreadable private key", cause)

    /** The private key signs only with a security key plugged in, which kendai can't ask for. */
    class SecurityKeyNeeded : FileSystemException("A key that needs a security key")

    /** The server won't let guests in: it signs every connection, as Windows 11's does. */
    class GuestRefused(val host: String, cause: Throwable? = null) :
        FileSystemException("$host doesn't let guests in", cause)

    /**
     * Kendai and the server have no way of connecting in common: no key exchange, cipher or the
     * like that both take.
     */
    class Incompatible(val host: String, cause: Throwable? = null) :
        FileSystemException("Nothing in common to connect to $host with", cause)

    /** The SMB share named for the server isn't on it. */
    class ShareMissing(val share: String) : FileSystemException("No share called $share")

    /** The first connection to an SFTP server: its key needs checking before it's trusted. */
    class HostKeyUnknown(val key: HostKey) : FileSystemException("New key ${key.fingerprint}")

    /** An SFTP server presented a different key from the one trusted when it was added. */
    class HostKeyChanged(val trusted: HostKey, val presented: HostKey) :
        FileSystemException("Key changed from ${trusted.fingerprint} to ${presented.fingerprint}")
}

/**
 * A server's identity key: its [algorithm] as SSH names it, `ssh-ed25519` say, and the fingerprint
 * it's shown and trusted by.
 */
@Serializable
data class HostKey(val algorithm: String, val fingerprint: String) {
    /** The kind of key as people say it: `ssh-ed25519` is ED25519, `ecdsa-sha2-nistp256` ECDSA. */
    val type: String
        get() = algorithm.removePrefix("ssh-").substringBefore('-').uppercase()
}

/** How long a server has to take a connection: one reached through Tailscale may be waking up. */
internal const val CONNECT_TIMEOUT_MILLIS = 20_000

/** How long a server has to answer each call: a NAS whose disks were asleep takes a while. */
internal const val ANSWER_TIMEOUT_MILLIS = 30_000

/** What [cause], or what's behind it, says about why a server couldn't be reached. */
private fun whyOf(cause: Throwable?): FileSystemException.Unreachable.Why =
    generateSequence(cause) { it.cause }
        .firstNotNullOfOrNull { e ->
            when {
                e is UnknownHostException -> FileSystemException.Unreachable.Why.UnknownName
                // Android and Java both say "Connection refused", Android with ECONNREFUSED.
                e is ConnectException &&
                    e.message.orEmpty().contains("refused", ignoreCase = true) ->
                    FileSystemException.Unreachable.Why.Refused
                else -> null
            }
        } ?: FileSystemException.Unreachable.Why.NoAnswer

/**
 * What [open] opens, run on [io]; closed again if the call is cancelled meanwhile, as withContext
 * then drops what it made, which would leave it open, and an SMB server won't delete a file that's
 * open.
 */
internal suspend fun <T : Closeable> openOn(io: CoroutineDispatcher, open: suspend () -> T): T {
    var opened: T? = null
    try {
        return withContext(io) { open().also { opened = it } }
    } catch (e: CancellationException) {
        opened?.close()
        throw e
    }
}

/** The secret that signs in to [server]. One that can't be opened is a login to enter again. */
internal suspend fun secretOf(secrets: Secrets, server: Server): Secret =
    try {
        secrets.read(server.id)
    } catch (e: SecretLost) {
        throw FileSystemException.AuthFailed(server.host, e)
    }

/** [parent] and [name] joined with one `/`. */
fun join(parent: String, name: String) =
    if (parent.endsWith('/')) parent + name else "$parent/$name"

/** The last part of [path]: its file or folder name. */
fun nameOf(path: String): String = path.trimEnd('/').substringAfterLast('/')

/** The folder [path] is in. */
fun parentOf(path: String): String = path.trimEnd('/').substringBeforeLast('/', "")
