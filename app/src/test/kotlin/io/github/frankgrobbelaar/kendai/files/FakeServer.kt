package io.github.frankgrobbelaar.kendai.files

import java.io.ByteArrayOutputStream
import java.util.Queue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A server's files for tests, held in memory: folders, and files with their bytes. */
class FakeServer(private val host: String = "nas") : FileSystem {
    private val files = ConcurrentHashMap<String, Pair<ByteArray, Long>>()
    private val folders = ConcurrentHashMap.newKeySet<String>().apply { add("/") }

    /** Whether it answers; one that doesn't is out of reach. */
    @Volatile var reachable = true

    /** What listing waits for before it answers, as a slow server keeps a look going. */
    @Volatile var holding: CompletableDeferred<Unit>? = null

    /** What finding a file waits for before it answers, as a slow server keeps a save going. */
    @Volatile var finding: CompletableDeferred<Unit>? = null

    /** Its clock: when the files it makes or writes now are changed. */
    @Volatile var now = MADE

    /**
     * Whether it opens files: one that lists its folders but won't open them dropped in between.
     */
    @Volatile var opens = true

    /** Whether the files it opens answer reads, as they don't once it's dropped while reading. */
    @Volatile var answers = true

    /**
     * Where the connection drops while each of the next files opened is read, one for each file, in
     * bytes from its start: reads past there fail, as when the connection drops part-way through.
     */
    val drops: Queue<Long> = ConcurrentLinkedQueue()

    /** The files whose reads fail, and what with, as a file the server can't read. */
    val unreadable: MutableMap<String, Exception> = ConcurrentHashMap()

    /** The folders it keeps out whoever asks, as a folder kept to its owner is. */
    val locked: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** The folders it's been asked to list so far, in order, whether it answered or not. */
    val listed = CopyOnWriteArrayList<String>()

    /** What listing any folder fails with, as a bug in kendai would, if anything. */
    @Volatile var bug: Exception? = null

    /** The folder whose listing finds the server stopped answering, from then on. */
    @Volatile var stopsAnsweringAt: String? = null

    /** The folders asked what identifies them. */
    val identified = CopyOnWriteArrayList<String>()

    /** The files it's been asked to open so far, in order, whether it answered or not. */
    val asked = CopyOnWriteArrayList<String>()

    /** The files opened so far, each as it was read. */
    val opened = CopyOnWriteArrayList<Pair<String, CountingSource>>()

    /** How many bytes have been read from its files. */
    val read: Long
        get() = opened.sumOf { it.second.read }

    /** Whether it takes changes: one that doesn't is read-only, as a share made so. */
    @Volatile var writable = true

    /** Whether it tells names apart by case, as Linux does; Windows doesn't. */
    @Volatile var caseSensitive = true

    /** How many more bytes it has room for, if it's running out: a write past them fails. */
    @Volatile var room: Long? = null

    /**
     * Where the connection drops while each of the next files made is written, one for each file,
     * in bytes from its start: writes past there fail, as when the connection drops part-way
     * through.
     */
    val writeDrops: Queue<Long> = ConcurrentLinkedQueue()

    /**
     * Whether a file the connection dropped in the middle of writing stays open, as an SMB server
     * holds one for hours: it can't be deleted or renamed meanwhile.
     */
    @Volatile var holdsDropped = false

    /** The files held open, as [holdsDropped] has them. */
    private val held = ConcurrentHashMap.newKeySet<String>()

    /**
     * The paths whose changes go through with their answers lost, one change for each, as when the
     * connection drops just after: a delete of one, or a rename from or to one, fails as if out of
     * reach.
     */
    val answersLost: MutableList<String> = CopyOnWriteArrayList()

    /**
     * Whether a change whose answer is lost leaves it out of reach, till it's [reachable] again.
     */
    @Volatile var outOfReachOnceLost = false

    /** The files deleted so far, in order. */
    val deleted = CopyOnWriteArrayList<String>()

    /** The links on it, each to the folder it leads to. */
    private val links = ConcurrentHashMap<String, String>()

    /** The junctions on it, each to the folder it leads to. */
    private val junctions = ConcurrentHashMap<String, String>()

    /**
     * Makes a link at [path] to the folder at [target], which it lists as a folder, as SFTP does.
     */
    fun link(path: String, target: String) {
        links[path] = target
        folder(parentOf(path))
    }

    /**
     * Makes a junction at [path] to the folder at [target]: a loop the server doesn't show as a
     * link, as a Windows junction or a bind mount. It lists it as a plain folder, and knows what's
     * through it by the path it's reached by.
     */
    fun junction(path: String, target: String) {
        junctions[path] = target
        folder(parentOf(path))
    }

    /**
     * Where [path] really is, with every link on the way followed, and every junction too unless
     * it's [named], as the server names what's through one.
     */
    private fun real(path: String, named: Boolean = false): String {
        val ways = if (named) links else links + junctions
        var real = path
        repeat(LINKS_FOLLOWED) {
            val way =
                ways.keys.filter { real == it || real.startsWith("$it/") }.maxByOrNull { it.length }
                    ?: return real
            real = ways.getValue(way) + real.removePrefix(way)
        }
        return real
    }

    /** Puts a file at [path], changed at [modified], with the folders it's in. */
    fun put(path: String, bytes: ByteArray, modified: Long = 1L) {
        files[path] = bytes to modified
        folder(parentOf(path))
    }

    /** Makes the folder at [path], with those it's in. */
    fun folder(path: String) {
        var folder = path.ifEmpty { "/" }
        while (folders.add(folder)) folder = parentOf(folder).ifEmpty { "/" }
    }

    /** Takes the file at [path] away, as someone else deleting it would. */
    fun remove(path: String) {
        files -= path
    }

    /** The paths of the files on it. */
    val paths: Set<String>
        get() = files.keys.toSet()

    /** The bytes of the file at [path], or null if there's none. */
    fun bytesOf(path: String): ByteArray? = files[path]?.first

    override suspend fun list(path: String): List<Entry> {
        holding?.await()
        listed += path
        bug?.let { throw it }
        if (path == stopsAnsweringAt) reachable = false
        val real = real(path)
        failureListing(path, real)?.let { throw it }
        val inside = { entry: String -> entry != real && parentOf(entry).ifEmpty { "/" } == real }
        val folderEntries =
            (folders.filter(inside) + junctions.keys.filter(inside)).map {
                Entry(nameOf(it), join(path, nameOf(it)), true, 0, 0)
            } +
                links.keys.filter(inside).map {
                    Entry(nameOf(it), join(path, nameOf(it)), true, 0, 0, id = real(it))
                }
        return folderEntries.sortedBy { it.name } +
            files.keys.filter(inside).sorted().map {
                val (bytes, modified) = files.getValue(it)
                Entry(nameOf(it), join(path, nameOf(it)), false, bytes.size.toLong(), modified)
            }
    }

    override suspend fun idOf(path: String): String {
        identified += path
        failureListing(path, real(path))?.let { throw it }
        return real(path, named = true)
    }

    /** What listing [path], really at [real], fails with, if it does. */
    private fun failureListing(path: String, real: String): FileSystemException? =
        when {
            !reachable -> FileSystemException.Unreachable(host)
            path in locked -> FileSystemException.AccessDenied(path)
            real !in folders -> FileSystemException.NotFound(path)
            else -> null
        }

    override suspend fun open(path: String): Source {
        asked += path
        if (!reachable || !opens) throw FileSystemException.Unreachable(host)
        val (bytes, _) = files[real(path)] ?: throw FileSystemException.NotFound(path)
        return CountingSource(bytes).also {
            it.failing = !answers
            it.failure = unreadable[path]
            it.dropsAt = drops.poll()
            opened += path to it
        }
    }

    override suspend fun find(path: String): Entry? {
        finding?.await()
        if (!reachable) throw FileSystemException.Unreachable(host)
        val real = real(path)
        files[real]?.let { (bytes, modified) ->
            return Entry(nameOf(path), path, false, bytes.size.toLong(), modified)
        }
        return if (real in folders) Entry(nameOf(path), path, true, 0, 0) else null
    }

    override suspend fun create(path: String): Sink {
        changing(path)
        making(path)
        files[path] = ByteArray(0) to now
        val drop = writeDrops.poll()
        return object : Sink {
            private val out = ByteArrayOutputStream()

            override fun write(from: ByteArray, at: Int, length: Int) {
                if (!reachable || (drop != null && out.size() + length > drop)) {
                    if (holdsDropped) held += path
                    throw FileSystemException.Unreachable(host)
                }
                room?.let { left ->
                    if (length > left) {
                        throw FileSystemException.Unwritable(
                            path,
                            FileSystemException.Unwritable.Why.NoSpace,
                        )
                    }
                    room = left - length
                }
                out.write(from, at, length)
                files[path] = out.toByteArray() to now
            }

            override fun finish() {
                if (!reachable) throw FileSystemException.Unreachable(host)
            }

            override fun close() = Unit
        }
    }

    override suspend fun makeFolder(path: String) {
        changing(path)
        making(path)
        folders += path
    }

    override suspend fun rename(from: String, to: String): Boolean {
        changing(from)
        val file = files[from] ?: throw FileSystemException.NotFound(from)
        making(to)
        files -= from
        files[to] = file
        answering(from, to)
        return true
    }

    override suspend fun delete(path: String) {
        // Not once its caller's cancelled, as a real server's call, on threads of its own, isn't.
        currentCoroutineContext().ensureActive()
        changing(path)
        files.remove(path) ?: throw FileSystemException.NotFound(path)
        deleted += path
        answering(path)
    }

    /**
     * Fails as changing [path] would on a server that's out of reach, or read-only, or that holds
     * it open.
     */
    private fun changing(path: String) {
        if (!reachable) throw FileSystemException.Unreachable(host)
        val why =
            when {
                !writable -> FileSystemException.Unwritable.Why.ReadOnly
                path in held -> FileSystemException.Unwritable.Why.Other
                else -> return
            }
        throw FileSystemException.Unwritable(path, why)
    }

    /** Fails as if out of reach after a change to [paths] whose answer is lost ([answersLost]). */
    private fun answering(vararg paths: String) {
        val lost = answersLost.firstOrNull { it in paths } ?: return
        answersLost.remove(lost)
        if (outOfReachOnceLost) reachable = false
        throw FileSystemException.Unreachable(host)
    }

    /** Fails as making something at [path] would where something's there, or no folder is. */
    private fun making(path: String) {
        if (taken(path)) {
            throw FileSystemException.Unwritable(path, FileSystemException.Unwritable.Why.NameTaken)
        }
        if (parentOf(path).ifEmpty { "/" } !in folders) throw FileSystemException.NotFound(path)
    }

    /** Whether something's at [path], as the server tells names apart. */
    private fun taken(path: String): Boolean =
        (files.keys + folders).any { it.equals(path, ignoreCase = !caseSensitive) }
}

/** How many links in a row a path can go through, as a server allows. */
private const val LINKS_FOLLOWED = 40

/** When the files it makes were changed. */
private const val MADE = 2L
