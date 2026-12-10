package io.github.frankgrobbelaar.kendai.files

import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.Closeable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** How a location on a server starts: `server:<id>`, then the path on it. */
private const val ON_SERVER = "server:"

/**
 * The location of [path] on the server with [serverId], as the library keeps it: `server:<id>` for
 * its top folder, and `server:<id>/Books/Moby-Dick.epub` for what's in it.
 */
fun serverLocation(serverId: String, path: String): String =
    ON_SERVER + serverId + path.trimEnd('/')

/** The server [location] is on, or null for a path on the device. */
fun serverIdOf(location: String): String? =
    if (location.startsWith(ON_SERVER)) location.removePrefix(ON_SERVER).substringBefore('/')
    else null

/** Where [location] is on its server: `/` for its top folder. */
fun serverPathOf(location: String): String =
    "/" + location.removePrefix(ON_SERVER).substringAfter('/', missingDelimiterValue = "")

/** Whether [location] is a server's top folder, `server:<id>`, which is named after the server. */
fun isServerTop(location: String): Boolean = location.startsWith(ON_SERVER) && '/' !in location

/**
 * The device's storage and every server's, as one file system over locations: a path on the device
 * goes to the device, and one on a server to that server's own, connected on first use. A server's
 * connection is closed when the server is changed or removed.
 */
class Locations(
    private val device: FileSystem,
    /** The server with an id, or null if there's none. */
    private val serverOf: suspend (String) -> Server?,
    private val connect: (Server) -> FileSystem,
) : FileSystem {
    private val lock = Mutex()
    private val connected = mutableMapOf<String, Connected>()

    override suspend fun list(path: String): List<Entry> {
        val serverId = serverIdOf(path) ?: return device.list(path)
        return serverFor(serverId).list(serverPathOf(path)).map {
            it.copy(path = serverLocation(serverId, it.path))
        }
    }

    override suspend fun open(path: String): Source {
        val serverId = serverIdOf(path) ?: return device.open(path)
        return serverFor(serverId).open(serverPathOf(path))
    }

    /** Lets go of the connections to servers that aren't among [servers] as they are now. */
    suspend fun keepOnly(servers: List<Server>) = lock.withLock {
        val gone = connected.filterValues { it.server !in servers }
        gone.forEach { (id, old) ->
            connected -= id
            (old.files as? Closeable)?.close()
        }
    }

    private suspend fun serverFor(serverId: String): FileSystem = lock.withLock {
        val server = serverOf(serverId) ?: throw FileSystemException.NotFound(ON_SERVER + serverId)
        val known = connected[serverId]
        if (known?.server == server) return@withLock known.files
        (known?.files as? Closeable)?.close()
        connect(server).also { connected[serverId] = Connected(server, it) }
    }

    /** A server's files, as connected for its details at the time. */
    private class Connected(val server: Server, val files: FileSystem)
}
