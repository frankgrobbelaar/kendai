package io.github.frankgrobbelaar.kendai.files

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

    /** What its reads fail with, if anything, as a file the server can't read does. */
    @Volatile var failure: Exception? = null

    /**
     * Where the connection it's read on drops, in bytes from the file's start, if it does: reads
     * that reach past there fail, as they do once the connection's lost.
     */
    @Volatile var dropsAt: Long? = null

    @Volatile
    var closes = 0
        private set

    /** What closing it fails with, if anything, as when the connection's lost as it closes. */
    @Volatile var closeFailure: Exception? = null

    override val size: Long = bytes.size.toLong()

    override fun read(position: Long, into: ByteArray, at: Int, length: Int): Int {
        check(!refusing()) { "Read from the server when it mustn't be" }
        val count = if (position >= size) -1 else minOf(length.toLong(), size - position).toInt()
        failureReading(position, count)?.let { throw it }
        if (count < 0) return -1
        bytes.copyInto(into, at, position.toInt(), position.toInt() + count)
        read += count
        reads++
        return count
    }

    /** What reading [count] bytes at [position] fails with, if it does. */
    private fun failureReading(position: Long, count: Int): Exception? {
        val drop = dropsAt
        return when {
            failing -> ConnectionLost("The server stopped answering")
            failure != null -> failure
            drop != null && position + count > drop -> ConnectionLost("The connection dropped")
            else -> null
        }
    }

    override fun close() {
        closes++
        closeFailure?.let { throw it }
    }
}
