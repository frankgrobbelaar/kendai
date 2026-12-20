package io.github.frankgrobbelaar.kendai.library

import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * The books kept offline from each server whose share changed, by their fingerprints, on no other
 * server, waiting for a look at the new share: those it doesn't find again leave the device then.
 * Written down in [file], if there's one, so they still wait if Android ends kendai first, even in
 * the middle of that look.
 */
internal class KeptFromOldShares(private val file: File?, private val io: CoroutineDispatcher) {
    private val one = Mutex()

    /** What's waiting, by server, read from [file] when it's first asked for. */
    private var waiting: Map<String, Set<String>>? = null

    /** How many times each server's share has changed while kendai's run ([add]). */
    private val changes = HashMap<String, Int>()

    /** The books waiting for a look at the new share of the server [serverId]. */
    suspend fun of(serverId: String): Set<String> = one.withLock { read()[serverId].orEmpty() }

    /**
     * The books waiting for a look at the [servers]' new shares, which wait until it's [done], as
     * they are as the look begins.
     */
    suspend fun waitingFor(servers: Set<String>): Waiting = one.withLock {
        Waiting(read().filterKeys { it in servers }, changes.filterKeys { it in servers })
    }

    /** Adds the books [kept] offline from each server's old share to those waiting. */
    suspend fun add(kept: Map<String, Set<String>>) = change { all ->
        for (serverId in kept.keys) changes[serverId] = (changes[serverId] ?: 0) + 1
        kept.entries.fold(all) { now, (serverId, books) ->
            now + (serverId to now[serverId].orEmpty() + books)
        }
    }

    /**
     * The servers whose shares have changed again since the look that found the books [waiting]
     * began: what it found of them may be of either share, so their books wait for the next.
     */
    suspend fun changedSince(waiting: Waiting): Set<String> = one.withLock {
        waiting.books.keys.filterTo(HashSet()) { changes[it] != waiting.changes[it] }
    }

    /**
     * Takes the books a look at their servers' new shares [settled] out of those waiting, but a
     * server's whose share has changed again since the look began, as [waiting] has it then: its
     * books are added again, and wait for the next.
     */
    suspend fun done(settled: Map<String, Set<String>>, waiting: Waiting) = change { all ->
        all.mapValues { (serverId, books) ->
            if (changes[serverId] != waiting.changes[serverId]) books
            else books - settled[serverId].orEmpty()
        }
    }

    /**
     * The [books] waiting for a look at each server's new share as it began, and how many times
     * each share had [changes] by then.
     */
    data class Waiting(val books: Map<String, Set<String>>, val changes: Map<String, Int>)

    /**
     * Takes the books waiting for the server [serverId] out, as it's removed: those that waited.
     */
    suspend fun forget(serverId: String): Set<String> = one.withLock {
        val all = read()
        all[serverId].orEmpty().also { if (serverId in all) write(all - serverId) }
    }

    private suspend fun change(how: (Map<String, Set<String>>) -> Map<String, Set<String>>) {
        one.withLock {
            val before = read()
            val after = how(before).filterValues { it.isNotEmpty() }
            if (after != before) write(after)
        }
    }

    private suspend fun read(): Map<String, Set<String>> {
        waiting?.let {
            return it
        }
        val read = file?.let { withContext(io) { readFrom(it) } }.orEmpty()
        waiting = read
        return read
    }

    /**
     * Keeps [now], and writes it down whole, in place of what was there, so being stopped half way,
     * even by the power going, leaves one or the other. What can't be written down, as on a device
     * that's full, still waits for as long as kendai runs.
     */
    private suspend fun write(now: Map<String, Set<String>>) {
        waiting = now
        val file = file ?: return
        withContext(io) {
            try {
                file.parentFile?.mkdirs()
                val part = File(file.parentFile, "${file.name}.part")
                FileOutputStream(part).use { out ->
                    out.write(Json.encodeToString(now).toByteArray())
                    out.fd.sync()
                }
                if (!part.renameTo(file)) throw IOException("Couldn't write ${file.name}")
            } catch (e: IOException) {
                Log.w(TAG, "Couldn't write down the books waiting for a new share", e)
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
                // Not what kendai writes: nothing waits.
                null
            } catch (_: IOException) {
                null
            }
    }
}
