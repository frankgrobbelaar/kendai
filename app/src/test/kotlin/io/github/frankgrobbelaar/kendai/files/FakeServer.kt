package io.github.frankgrobbelaar.kendai.files

import java.util.Queue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred

/** A server's files for tests, held in memory: folders, and files with their bytes. */
class FakeServer(private val host: String = "nas") : FileSystem {
    private val files = ConcurrentHashMap<String, Pair<ByteArray, Long>>()
    private val folders = ConcurrentHashMap.newKeySet<String>().apply { add("/") }

    /** Whether it answers; one that doesn't is out of reach. */
    @Volatile var reachable = true

    /** What listing waits for before it answers, as a slow server keeps a look going. */
    @Volatile var holding: CompletableDeferred<Unit>? = null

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

    fun delete(path: String) {
        files -= path
    }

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
}

/** How many links in a row a path can go through, as a server allows. */
private const val LINKS_FOLLOWED = 40
