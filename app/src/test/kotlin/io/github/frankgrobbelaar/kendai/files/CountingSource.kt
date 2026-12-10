package io.github.frankgrobbelaar.kendai.files

import java.io.IOException

/**
 * A file on a pretend server, read from [bytes]: it counts what's asked of it, can be made to fail,
 * and can refuse to be read at all while [refusing] says so.
 */
class CountingSource(
    private val bytes: ByteArray,
    private val refusing: () -> Boolean = { false },
) : Source {
    /** How many bytes have been read from it. */
    @Volatile
    var read = 0L
        private set

    /** How many reads it's had. */
    @Volatile
    var reads = 0
        private set

    /** Whether reads fail, as when the server stops answering. */
    @Volatile var failing = false

    @Volatile
    var closes = 0
        private set

    override val size: Long = bytes.size.toLong()

    override fun read(position: Long, into: ByteArray, at: Int, length: Int): Int {
        check(!refusing()) { "Read from the server when it mustn't be" }
        if (failing) throw IOException("The server stopped answering")
        if (position >= size) return -1
        val count = minOf(length.toLong(), size - position).toInt()
        bytes.copyInto(into, at, position.toInt(), position.toInt() + count)
        read += count
        reads++
        return count
    }

    override fun close() {
        closes++
    }
}
