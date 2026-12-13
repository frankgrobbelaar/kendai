package io.github.frankgrobbelaar.kendai.files

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** A server's files for tests, held in memory: folders, and files with their bytes. */
class FakeServer(private val host: String = "nas") : FileSystem {
    private val files = ConcurrentHashMap<String, Pair<ByteArray, Long>>()
    private val folders = ConcurrentHashMap.newKeySet<String>().apply { add("/") }

    /** Whether it answers; one that doesn't is out of reach. */
    @Volatile var reachable = true

    /**
     * Whether it opens files: one that lists its folders but won't open them dropped in between.
     */
    @Volatile var opens = true

    /** Whether the files it opens answer reads, as they don't once it's dropped while reading. */
    @Volatile var answers = true

    /** The files whose reads fail, and what with, as a file the server can't read. */
    val unreadable: MutableMap<String, Exception> = ConcurrentHashMap()

    /** The folders it keeps out whoever asks, as a folder kept to its owner is. */
    val locked: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** The folders it's been asked to list so far, in order, whether it answered or not. */
    val listed = CopyOnWriteArrayList<String>()

    /** The files it's been asked to open so far, in order, whether it answered or not. */
    val asked = CopyOnWriteArrayList<String>()

    /** The files opened so far, each as it was read. */
    val opened = CopyOnWriteArrayList<Pair<String, CountingSource>>()

    /** How many bytes have been read from its files. */
    val read: Long
        get() = opened.sumOf { it.second.read }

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
        listed += path
        failureListing(path)?.let { throw it }
        val inside = { entry: String -> entry != path && parentOf(entry).ifEmpty { "/" } == path }
        return folders.filter(inside).sorted().map { Entry(nameOf(it), it, true, 0, 0) } +
            files.keys.filter(inside).sorted().map {
                val (bytes, modified) = files.getValue(it)
                Entry(nameOf(it), it, false, bytes.size.toLong(), modified)
            }
    }

    /** What listing [path] fails with, if it does. */
    private fun failureListing(path: String): FileSystemException? =
        when {
            !reachable -> FileSystemException.Unreachable(host)
            path in locked -> FileSystemException.AccessDenied(path)
            path !in folders -> FileSystemException.NotFound(path)
            else -> null
        }

    override suspend fun open(path: String): Source {
        asked += path
        if (!reachable || !opens) throw FileSystemException.Unreachable(host)
        val (bytes, _) = files[path] ?: throw FileSystemException.NotFound(path)
        return CountingSource(bytes).also {
            it.failing = !answers
            it.failure = unreadable[path]
            opened += path to it
        }
    }
}
