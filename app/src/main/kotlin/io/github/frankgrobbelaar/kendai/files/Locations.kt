package io.github.frankgrobbelaar.kendai.files

import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean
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

/** Where [location] is to the file system it's on: on the device, or on its server. */
fun pathWithin(location: String): String =
    if (serverIdOf(location) == null) location else serverPathOf(location)

/** Whether [location] is a server's top folder, `server:<id>`, which is named after the server. */
fun isServerTop(location: String): Boolean = location.startsWith(ON_SERVER) && '/' !in location

/**
 * The device's storage and every server's, as one file system over locations: a path on the device
 * goes to the device, and one on a server to that server's own, connected on first use. A server's
 * connection is let go of when the server is changed or removed, and closed once no listing or file
 * open on it needs it.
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
        val server = serverFor(serverId)
        try {
            return server.files.list(serverPathOf(path)).map {
                it.copy(path = serverLocation(serverId, it.path))
            }
        } finally {
            server.release()
        }
    }

    override suspend fun idOf(path: String): String? {
        val serverId = serverIdOf(path) ?: return device.idOf(path)
        val server = serverFor(serverId)
        try {
            return server.files.idOf(serverPathOf(path))
        } finally {
            server.release()
        }
    }

    override suspend fun open(path: String): Source {
        val serverId = serverIdOf(path) ?: return device.open(path)
        val server = serverFor(serverId)
        var source: Source? = null
        try {
            source = server.files.open(serverPathOf(path))
            return Releasing(source, server)
        } finally {
            if (source == null) server.release()
        }
    }

    override suspend fun find(path: String): Entry? {
        val serverId = serverIdOf(path) ?: return device.find(path)
        return onServer(serverId) { it.find(serverPathOf(path))?.copy(path = path) }
    }

    override suspend fun create(path: String): Sink {
        val serverId = serverIdOf(path) ?: return device.create(path)
        val server = serverFor(serverId)
        var sink: Sink? = null
        try {
            sink = server.files.create(serverPathOf(path))
            return ReleasingSink(sink, server)
        } finally {
            if (sink == null) server.release()
        }
    }

    override suspend fun makeFolder(path: String) {
        val serverId = serverIdOf(path) ?: return device.makeFolder(path)
        onServer(serverId) { it.makeFolder(serverPathOf(path)) }
    }

    /** False for [to] on another server, or on the device, from one, as well as another volume. */
    override suspend fun rename(from: String, to: String): Boolean {
        val serverId = serverIdOf(from)
        return when {
            serverIdOf(to) != serverId -> false
            serverId == null -> device.rename(from, to)
            else -> onServer(serverId) { it.rename(serverPathOf(from), serverPathOf(to)) }
        }
    }

    override suspend fun delete(path: String) {
        val serverId = serverIdOf(path) ?: return device.delete(path)
        onServer(serverId) { it.delete(serverPathOf(path)) }
    }

    /** Does [block] with the files of the server with [serverId], in use meanwhile. */
    private suspend fun <T> onServer(serverId: String, block: suspend (FileSystem) -> T): T {
        val server = serverFor(serverId)
        try {
            return block(server.files)
        } finally {
            server.release()
        }
    }

    /** Lets go of the connections to servers that aren't among [servers] as they are now. */
    suspend fun keepOnly(servers: List<Server>) = lock.withLock {
        val gone = connected.filterValues { it.server !in servers }
        gone.forEach { (id, old) ->
            connected -= id
            old.letGo()
        }
    }

    /** The connection to the server with [serverId], in use until it's released. */
    private suspend fun serverFor(serverId: String): Connected = lock.withLock {
        val server = serverOf(serverId) ?: throw FileSystemException.NotFound(ON_SERVER + serverId)
        val known = connected[serverId]
        val current =
            if (known?.server == server) {
                known
            } else {
                known?.letGo()
                Connected(server, connect(server)).also { connected[serverId] = it }
            }
        current.apply { use() }
    }
}

/**
 * A server's files, as connected for its details at the time. Once it's let go of, it's closed as
 * soon as nothing's using it, so a walk or a book open on it carries on.
 */
private class Connected(val server: Server, val files: FileSystem) {
    private var users = 0
    private var gone = false

    fun use() {
        synchronized(this) { users++ }
    }

    fun release() {
        synchronized(this) {
            users--
            closeIfDone()
        }
    }

    fun letGo() {
        synchronized(this) {
            gone = true
            closeIfDone()
        }
    }

    private fun closeIfDone() {
        if (gone && users == 0) (files as? Closeable)?.close()
    }
}

/** [source], done with on [server] once it's closed. */
private class Releasing(private val source: Source, private val server: Connected) :
    Source by source {
    private val closed = AtomicBoolean()

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            source.close()
        } finally {
            server.release()
        }
    }
}

/** [sink], done with on [server] once it's closed. */
private class ReleasingSink(private val sink: Sink, private val server: Connected) : Sink by sink {
    private val closed = AtomicBoolean()

    override fun finish() {
        try {
            sink.finish()
        } finally {
            close()
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            sink.close()
        } finally {
            server.release()
        }
    }
}
