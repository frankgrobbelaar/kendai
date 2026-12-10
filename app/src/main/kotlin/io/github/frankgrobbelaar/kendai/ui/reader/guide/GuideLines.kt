package io.github.frankgrobbelaar.kendai.ui.reader.guide

import android.util.Log
import android.util.LruCache
import androidx.compose.runtime.Stable
import io.github.frankgrobbelaar.kendai.books.Guide
import io.github.frankgrobbelaar.kendai.books.GuideIndex
import java.io.IOException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A guide's lines, as the reader shows them: read from its file a block at a time as they come onto
 * the screen, and the blocks next to them ahead of time, and kept for a while, so scrolling back
 * doesn't read them again. The whole guide is never in memory at once, but the blocks on the screen
 * and either side of it always are, however long their lines.
 */
@Stable
class GuideLines internal constructor(private val guide: Guide) {
    /** Where each line is, how the guide is laid out, and its sections. */
    val index: GuideIndex
        get() = guide.index

    /** How many lines the guide has. */
    val count: Int
        get() = guide.index.lines

    private val kept =
        object : LruCache<Int, List<String>>(KEPT_LETTERS) {
            // A block of long lines takes as much room as many blocks of short ones.
            override fun sizeOf(key: Int, value: List<String>): Int = lettersIn(value)
        }
    private val reading = Mutex()

    /** Line [line], counting from 0, if it's been read and is still kept. */
    fun kept(line: Int): String? = kept[line / BLOCK]?.getOrNull(line % BLOCK)

    /** Line [line], read from the guide unless it's kept; empty if the guide can't be read. */
    suspend fun line(line: Int): String = blockOf(line / BLOCK).getOrElse(line % BLOCK) { "" }

    /** Reads the next block or the one before ahead of time, if [line] is near that end of its. */
    suspend fun readAround(line: Int) {
        val block = line / BLOCK
        val at = line % BLOCK
        if (at >= BLOCK - AHEAD && (block + 1) * BLOCK < count) blockOf(block + 1)
        if (at < AHEAD && block > 0) blockOf(block - 1)
    }

    private suspend fun blockOf(block: Int): List<String> =
        kept[block]
            // One read at a time, so lines that come onto the screen together read their block
            // once.
            ?: reading.withLock { kept[block] ?: read(block)?.also { keep(block, it) } }
            ?: emptyList()

    /**
     * Keeps block [block], of [lines], with room for [KEPT_AROUND] blocks as long as the longest of
     * the [KEPT_AROUND] read or shown last, the ones around the place being read: so the one read
     * ahead never lets go of the one on the screen, nor does one too long for the room let go of
     * itself, as a guide with no line breaks, split as long as lines go, or one of lines of tabs
     * would; and once the reader has read on past such blocks, the room is the usual again.
     */
    private fun keep(block: Int, lines: List<String>) {
        val room = KEPT_AROUND * lettersIn(lines)
        if (room > kept.maxSize()) kept.resize(room)
        kept.put(block, lines)
        val around = kept.snapshot().values.toList().takeLast(KEPT_AROUND)
        kept.resize(maxOf(KEPT_LETTERS, KEPT_AROUND * around.maxOf(::lettersIn)))
    }

    private suspend fun read(block: Int): List<String>? {
        val from = block * BLOCK
        return try {
            guide.lines(from, minOf(count, from + BLOCK))
        } catch (e: IOException) {
            // Gone from under the reader, as on a card taken out: the lines show empty, and are
            // read again as they come back onto the screen.
            Log.w(TAG, "Couldn't read the guide from line ${from + 1}", e)
            null
        }
    }

    private companion object {
        const val TAG = "GuideLines"

        /** How many lines are read at once: a few screens' worth, some kilobytes. */
        const val BLOCK = 256

        /**
         * How many letters of the blocks are kept, each line counting one more: a few megabytes,
         * tens of thousands of a usual guide's lines around the place being read. Blocks of long
         * lines around it make more room, for [KEPT_AROUND] of them, while they're around it.
         */
        const val KEPT_LETTERS = 2 * 1024 * 1024

        /**
         * How many blocks of the longest read are kept at least: the one on the screen, and one
         * either side.
         */
        const val KEPT_AROUND = 3

        /** How near the end of a block the next one is read ahead of time. */
        const val AHEAD = 96
    }
}

/** How much room [lines] take: their letters, and one more for each. */
private fun lettersIn(lines: List<String>): Int = lines.sumOf { it.length + 1 }

/**
 * Whether [line] says something in words: a letter or a digit at least, as a rule across the page
 * or a picture drawn in symbols doesn't.
 */
internal fun hasWords(line: String): Boolean = line.any(Char::isLetterOrDigit)
