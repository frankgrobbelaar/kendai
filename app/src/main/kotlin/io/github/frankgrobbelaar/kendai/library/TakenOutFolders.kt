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
import kotlinx.serialization.json.Json

/**
 * The folders taken out of the library that Undo may still put back, by their paths, each with its
 * books kept offline, by their fingerprints, which keep their room until it's let go. Written down
 * in [file], if there's one, so the books of a folder kendai ended before letting go, as when it's
 * swiped away while Undo is offered, are still let go: as it next starts ([letGoLeftovers]). A
 * folder the library looks through again by then, added back meanwhile, keeps its books' room, as
 * its next look finds them there.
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
    private val one = Mutex()

    /** What's written down, read from [file] when it's first asked for. */
    private var written: Map<String, Set<String>>? = null

    /** What [file] held as it was first read: the folders taken out before kendai started. */
    private var before = emptyMap<String, Set<String>>()

    /** Writes down the folder [removed] took out, with those of its books kept offline. */
    suspend fun takenOut(removed: RemovedFolder) {
        val kept = keptOffline()
        val keeping = removed.leaving.filterTo(mutableSetOf()) { it in kept }
        change { all -> all + (removed.path to all[removed.path].orEmpty() + keeping) }
    }

    /** Forgets the folder [removed] took out, put back with its books kept offline. */
    suspend fun putBack(removed: RemovedFolder) = done(removed.path, removed.leaving)

    /**
     * Lets the folder [removed] took out go: its books kept offline free their room, but those
     * [staying] in the library, as on a server it looks through again by then, or all of them if it
     * looks through the folder again.
     */
    suspend fun letGo(removed: RemovedFolder, staying: Set<String>) {
        if (!tree().includes(removed.path)) {
            val kept = keptOffline()
            (removed.leaving - staying).filter { it in kept }.forEach { freeOffline(it) }
        }
        done(removed.path, removed.leaving)
    }

    /**
     * Lets go the folders taken out as kendai ran before, that it ended before letting go, as
     * [letGo] would have: their books kept offline free their room, but those [staying] in the
     * library, asked only if there are any, and those of a folder it looks through again.
     */
    suspend fun letGoLeftovers(staying: suspend () -> Set<String>) {
        val left = one.withLock {
            read()
            before
        }
        if (left.isEmpty()) return
        val now = tree()
        val (back, gone) = left.entries.partition { now.includes(it.key) }
        // Kept offline as their folders were taken out: freeing one gone since does nothing.
        val freeing = gone.flatMap { it.value }.toSet() - back.flatMap { it.value }.toSet()
        if (freeing.isNotEmpty()) (freeing - staying()).forEach { freeOffline(it) }
        left.forEach { (path, kept) -> done(path, kept) }
    }

    /** Takes the books [kept] offline of the folder at [path], put back or let go, out. */
    private suspend fun done(path: String, kept: Set<String>) = change { all ->
        all + (path to all[path].orEmpty() - kept)
    }

    private suspend fun change(how: (Map<String, Set<String>>) -> Map<String, Set<String>>) {
        one.withLock {
            val now = read()
            val after = how(now).filterValues { it.isNotEmpty() }
            if (after != now) write(after)
        }
    }

    private suspend fun read(): Map<String, Set<String>> {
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
    private suspend fun write(now: Map<String, Set<String>>) {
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
        fun readFrom(file: File): Map<String, Set<String>>? =
            try {
                if (!file.isFile) null
                else Json.decodeFromString<Map<String, Set<String>>>(file.readText())
            } catch (_: IllegalArgumentException) {
                // Not what kendai writes: nothing's waiting.
                null
            } catch (_: IOException) {
                null
            }
    }
}
