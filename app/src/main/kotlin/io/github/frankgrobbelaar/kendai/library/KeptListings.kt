package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * A server's [files] as counting asks what's in its folders: each folder listed once, and kept, so
 * counting it again, or a folder it's in, doesn't ask the server again, and two counts wanting one
 * at once share the one listing. The server's asked no more than [AT_ONCE] things at a time, what
 * identifies a folder too, as it answers them one after another anyway. A listing asked for is
 * waited for, and kept, even once the count that wanted it has stopped, as the server answers all
 * the same, and the next count may want it. Past [MOST_KEPT] entries, those listed longest ago go,
 * as a big server's would fill the memory.
 */
internal class KeptListings(private val files: FileSystem) : FileSystem by files {
    private val turns = Semaphore(AT_ONCE)

    /** What's in each folder kept, those listed longest ago first. */
    private val kept = LinkedHashMap<String, List<Entry>>()
    private var entries = 0

    /** The folders being listed, for others wanting one meanwhile to wait for. */
    private val asked = HashMap<String, CompletableDeferred<List<Entry>>>()

    override suspend fun list(path: String): List<Entry> {
        val (listing, asking) =
            synchronized(kept) {
                kept[path]?.let {
                    return it
                }
                val known = asked[path]
                if (known != null) known to false
                else CompletableDeferred<List<Entry>>().also { asked[path] = it } to true
            }
        return if (asking) ask(path, listing) else waitFor(listing, path)
    }

    override suspend fun idOf(path: String): String? = turns.withPermit { files.idOf(path) }

    /**
     * What's in the folder at [path] as it is now, asked for in its turn, as a chooser lists the
     * folder open, though it's kept; and kept for counting.
     */
    suspend fun listAfresh(path: String): List<Entry> =
        turns.withPermit { files.list(path) }.also { synchronized(kept) { keep(path, it) } }

    /** Lists the folder at [path] in its turn, for [listing]: once asked, to the end. */
    private suspend fun ask(path: String, listing: CompletableDeferred<List<Entry>>): List<Entry> =
        try {
            turns.withPermit {
                withContext(NonCancellable) {
                    files.list(path).also {
                        synchronized(kept) { keep(path, it) }
                        listing.complete(it)
                    }
                }
            }
        } catch (e: FileSystemException) {
            // Those waiting for it hear the same.
            listing.completeExceptionally(e)
            throw e
        } finally {
            synchronized(kept) { asked -= path }
            // Stopped before its turn: those waiting for it ask for themselves.
            listing.cancel()
        }

    /**
     * What [listing] finds in the folder at [path], or, if whatever asked for it stopped before its
     * turn, what asking again finds.
     */
    private suspend fun waitFor(listing: Deferred<List<Entry>>, path: String): List<Entry> =
        try {
            listing.await()
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            list(path)
        }

    private fun keep(path: String, listing: List<Entry>) {
        kept.put(path, listing)?.let { entries -= it.size }
        entries += listing.size
        val oldest = kept.values.iterator()
        while (entries > MOST_KEPT && kept.size > 1) {
            entries -= oldest.next().size
            oldest.remove()
        }
    }

    private companion object {
        const val AT_ONCE = 4
        const val MOST_KEPT = 20_000
    }
}
