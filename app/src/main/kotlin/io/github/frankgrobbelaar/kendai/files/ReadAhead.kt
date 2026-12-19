package io.github.frankgrobbelaar.kendai.files

import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/**
 * A server's file read through memory, for a book's details. What's read is kept, a page at a time,
 * so the many small reads the details take become a few requests. A miss reads ahead: 16 KB, then
 * twice as much each time reads run on from the last, up to 1 MB. The most recent [keptBytes] are
 * kept. Past [limitBytes] asked of the server in all, reads fail with [TooMuch]: a book that would
 * need more keeps what was read of its details, until a copy of it is read whole.
 */
class ReadAhead(
    private val source: Source,
    private val limitBytes: Long = LIMIT_BYTES,
    keptBytes: Int = KEPT_BYTES,
) : Source {
    override val size: Long = source.size

    /** How many bytes have been asked of the server so far. */
    var asked = 0L
        private set

    /**
     * Why reading stopped short, if it has: [TooMuch], or a read that failed, which is noted over
     * it, as then what's read isn't to be trusted as the whole book: the connection lost
     * ([ConnectionLost]), which nothing is noted over, or the file's own failure.
     */
    var failure: IOException? = null
        private set

    /** The connection to the server, lost, if it was: none of the server's files can be read. */
    val dropped: ConnectionLost?
        get() = failure as? ConnectionLost

    private var closed = false

    private val keptPages = keptBytes / PAGE
    private val pages =
        object : LinkedHashMap<Long, ByteArray>(INITIAL_PAGES, LOAD, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>) =
                size > keptPages
        }
    private var ahead = FIRST_PAGES
    private var lastEnd = -1L

    @Synchronized
    override fun read(position: Long, into: ByteArray, at: Int, length: Int): Int {
        if (position >= size) return -1
        require(position >= 0) { "No byte at $position, before the file's start" }
        val count = minOf(length.toLong(), size - position).toInt()
        // What's too big to keep is read straight through, rather than through pages it'd push out.
        if (count > keptPages / 2 * PAGE) {
            ask(count) { source.readFully(position, into, at, count) }
            return count
        }
        var done = 0
        while (done < count) {
            val here = position + done
            val page = pages[here / PAGE] ?: fetchFrom(here / PAGE, position + count)
            done += copy(page, here, into, at + done, count - done)
        }
        return count
    }

    /** Whether [whole] can read the whole file within [limitBytes] asked of the server in all. */
    val fitsWhole: Boolean
        @Synchronized get() = affords(size)

    /** Whether [length] more bytes can be asked of the server, within [limitBytes] in all. */
    @Synchronized fun affords(length: Long): Boolean = length <= limitBytes - asked

    /**
     * The whole file, read into memory, within [limitBytes] asked of the server in all, as any read
     * is: a file that would take more fails with [TooMuch] at once, before anything more is asked.
     */
    @Synchronized
    fun whole(): ByteArray {
        if (!fitsWhole) throw tooMuch()
        return ByteArray(size.toInt()).also { readFully(0, it) }
    }

    /**
     * Stops reading, as reading on would take more than a book's details are worth: fails with
     * [TooMuch], noted as a read past the limit is.
     */
    @Synchronized fun enough(): Nothing = throw tooMuch()

    /**
     * Closes the server's file, once however often it's asked, as a reader may close it too. A
     * connection lost as it closes is noted, as one lost reading it is.
     */
    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        note { source.close() }
    }

    /** Copies [page]'s bytes from [here] on to [into], at most [most]; returns how many. */
    private fun copy(page: ByteArray, here: Long, into: ByteArray, at: Int, most: Int): Int {
        val from = (here % PAGE).toInt()
        val part = minOf(most, page.size - from)
        // Pages are kept whole, all but the file's last, so each one read gives something.
        check(part > 0) { "Page ${here / PAGE} holds ${page.size} bytes, not byte $here" }
        page.copyInto(into, at, from, from + part)
        return part
    }

    /**
     * Reads whole pages from [first] on: at least up to [until], and at least [ahead] of them,
     * stopping at one held already or the end of the file. Returns the first. A page is only ever
     * kept whole, but for the file's last, so what's held never stops part-way through one.
     */
    private fun fetchFrom(first: Long, until: Long): ByteArray {
        val start = first * PAGE
        // Reads that carry on from the last read ahead further each time.
        ahead = if (start == lastEnd) minOf(ahead * 2, MOST_PAGES) else FIRST_PAGES
        val wanted = maxOf(until, start + ahead.toLong() * PAGE)
        var end = ((wanted + PAGE - 1) / PAGE * PAGE).coerceAtMost(size)
        var page = first + 1
        while (page * PAGE < end) {
            if (page in pages) end = page * PAGE
            page++
        }
        val length = (end - start).toInt()
        val bytes = ByteArray(length)
        ask(length) { source.readFully(start, bytes) }
        lastEnd = end
        val read =
            (0 until length step PAGE).map { bytes.copyOfRange(it, minOf(it + PAGE, length)) }
        read.forEachIndexed { index, page -> pages[first + index] = page }
        return read.first()
    }

    /** Asks the server for [length] bytes with [read], within the limit, noting a failure. */
    private inline fun ask(length: Int, read: () -> Unit) {
        if (asked + length > limitBytes) throw tooMuch()
        noting(read)
        asked += length
    }

    /**
     * Runs [read], noting how it failed, if it did. Once the connection's lost, nothing more is
     * asked of the server: each read fails as the one that found it lost did.
     */
    private inline fun noting(read: () -> Unit) {
        dropped?.let { throw it }
        note(read)
    }

    /** Runs [action], noting how it failed, if it did, any way but being cancelled. */
    private inline fun note(action: () -> Unit) {
        try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (expected: Exception) {
            // A source's own runtime failure fails the read as much as an I/O one does.
            val failed = expected as? IOException ?: IOException(expected)
            if (failure !is ConnectionLost) failure = failed
            throw failed
        }
    }

    /** [TooMuch], noted as the failure unless the server failed to answer first. */
    private fun tooMuch() =
        TooMuch("More than $limitBytes bytes to read without downloading it").also {
            if (failure == null) failure = it
        }

    /** More to read than a book's details are worth without downloading the book. */
    class TooMuch(message: String) : IOException(message)

    private companion object {
        const val PAGE = 16 * 1024
        const val FIRST_PAGES = 1
        const val MOST_PAGES = 64
        const val KEPT_BYTES = 4 * 1024 * 1024
        const val LIMIT_BYTES = 16L * 1024 * 1024
        const val INITIAL_PAGES = 64
        const val LOAD = 0.75f
    }
}
