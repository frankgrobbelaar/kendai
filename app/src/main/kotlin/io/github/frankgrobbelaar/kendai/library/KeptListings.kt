package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FileSystem
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * A server's [files] as counting lists its folders: no more than [AT_ONCE] at a time, as a server
 * answers them one after another anyway, and each kept once it's listed, so counting a folder
 * again, or one inside a folder counted already, doesn't ask the server again. Past [MOST_KEPT]
 * entries, those listed longest ago go, as a big server's would fill the memory.
 */
internal class KeptListings(private val files: FileSystem) : FileSystem by files {
    private val turns = Semaphore(AT_ONCE)

    /** What's in each folder kept, those listed longest ago first. */
    private val kept = LinkedHashMap<String, List<Entry>>()
    private var entries = 0

    override suspend fun list(path: String): List<Entry> =
        synchronized(kept) { kept[path] }
            ?: turns.withPermit { files.list(path) }.also { keep(path, it) }

    private fun keep(path: String, listing: List<Entry>) =
        synchronized(kept) {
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
