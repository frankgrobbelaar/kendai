package io.github.frankgrobbelaar.kendai.library

import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A folder taken out of the library, as written down: its [path], and its books kept offline, by
 * their fingerprints, each with where its files in the folder were.
 */
@Serializable internal data class TakenOut(val path: String, val kept: Map<String, List<String>>)

/**
 * The folders taken out of the library that Undo may still put back, each by its taking out
 * ([RemovedFolder.id]), with its books kept offline, which keep their room until it's let go.
 * Written down in [file], if there's one, so the books of a folder kendai ended before letting go,
 * as when it's swiped away while Undo is offered, are still let go: as it next starts
 * ([letGoLeftovers]). A book with a file where the library looks again by then, as in the folder
 * added back, or a folder inside it, keeps its room, as its next look finds it there; and so does
 * one another folder taken out keeps, as Undo may put that back.
 */
internal class TakenOutFolders(
    private val file: File?,
    /** The fingerprints of the books kept offline. */
    private val keptOffline: () -> Set<String>,
    /** Frees the room a book kept offline takes, by its fingerprint. */
    private val freeOffline: suspend (String) -> Unit,
    /** The library's folders, and those left out of them, as they are now. */
    private val tree: suspend () -> FolderTree,
    private val io: CoroutineDispatcher,
) {
    /** Held while what's written down is read or changed, and while folders are let go by it. */
    private val one = Mutex()

    /** What's written down, read from [file] when it's first asked for. */
    private var written: Map<String, TakenOut>? = null

    /** What [file] held as it was first read: the folders taken out before kendai started. */
    private var before = emptyMap<String, TakenOut>()

    /**
     * Takes a folder out with [remove], and writes it down with those of its books kept offline, in
     * one, so a folder let go meanwhile knows what Undo may still put back.
     */
    suspend fun takeOut(remove: suspend () -> RemovedFolder): RemovedFolder = one.withLock {
        val removed = remove()
        val kept = keptOffline()
        val keeping =
            removed.leaving
                .filter { it in kept }
                .associateWith { book ->
                    removed.copies.filter { it.fingerprint == book }.map { it.path }
                }
        if (keeping.isNotEmpty()) {
            write(read() + (removed.id to TakenOut(removed.path, keeping)))
        }
        removed
    }

    /** Forgets the folder [removed] took out, put back with its books kept offline. */
    suspend fun putBack(removed: RemovedFolder) = one.withLock { forget(setOf(removed.id)) }

    /**
     * Lets the folder [removed] took out go: its books kept offline free their room, but those
     * [staying] in the library, as on a server it looks through again by then.
     */
    suspend fun letGo(removed: RemovedFolder, staying: Set<String>) = one.withLock {
        letGo(setOf(removed.id)) { staying }
    }

    /**
     * Lets go the folders taken out as kendai ran before, that it ended before letting go, as
     * [letGo] would have, the books [staying] in the library asked only if any would go.
     */
    suspend fun letGoLeftovers(staying: suspend () -> Set<String>) = one.withLock {
        read()
        if (before.isNotEmpty()) letGo(before.keys, staying)
    }

    /**
     * Lets the folders taken out as [ids] go: their books kept offline free their room, but those
     * [staying], those with a file where the library looks now, and those the folders taken out but
     * not let go keep. Held by [one].
     */
    private suspend fun letGo(ids: Set<String>, staying: suspend () -> Set<String>) {
        val (going, waiting) = read().entries.partition { it.key in ids }
        val kept = keptOffline()
        val now = tree()
        val held = waiting.flatMapTo(HashSet()) { it.value.kept.keys }
        val freeing =
            going
                .flatMap { it.value.kept.entries }
                .groupBy({ it.key }, { it.value })
                .filter { (book, files) ->
                    book in kept && book !in held && files.flatten().none(now::holds)
                }
                .keys
        if (freeing.isNotEmpty()) (freeing - staying()).forEach { freeOffline(it) }
        forget(ids)
    }

    /** Takes the folders taken out as [ids], put back or let go, out of what's written down. */
    private suspend fun forget(ids: Set<String>) {
        val now = read()
        if (now.keys.any { it in ids }) write(now - ids)
    }

    private suspend fun read(): Map<String, TakenOut> {
        written?.let {
            return it
        }
        val read = file?.let { withContext(io) { readFrom(it) } }.orEmpty()
        written = read
        before = read
        return read
    }

    /**
     * Keeps [now], and writes it down whole, in place of what was there, so being stopped half way,
     * even by the power going, leaves one or the other. What can't be written down, as on a device
     * that's full, is still let go of as kendai runs.
     */
    private suspend fun write(now: Map<String, TakenOut>) {
        written = now
        val file = file ?: return
        withContext(io) {
            try {
                file.parentFile?.mkdirs()
                val part = File(file.parentFile, "${file.name}.part")
                FileOutputStream(part).use { out ->
                    out.write(Json.encodeToString(now).toByteArray())
                    out.fd.sync()
                }
                Files.move(part.toPath(), file.toPath(), ATOMIC_MOVE)
            } catch (e: IOException) {
                Log.w(TAG, "Couldn't write down the folders taken out", e)
            }
        }
    }

    private companion object {
        const val TAG = "Library"

        /** What [file] holds, or nothing if it isn't there, or can't be read. */
        fun readFrom(file: File): Map<String, TakenOut>? =
            try {
                if (!file.isFile) null
                else Json.decodeFromString<Map<String, TakenOut>>(file.readText())
            } catch (_: IllegalArgumentException) {
                // Not what kendai writes, as one written before it noted where the files were.
                null
            } catch (_: IOException) {
                null
            }
    }
}
