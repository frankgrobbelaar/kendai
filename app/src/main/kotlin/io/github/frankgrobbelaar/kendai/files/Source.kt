package io.github.frankgrobbelaar.kendai.files

import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * A file's bytes, to read from anywhere in it: a file on the device, or one on a server, where each
 * read may cross the network. Reads block, so they're made off the main thread, and fail with an
 * [IOException].
 */
interface Source : Closeable {
    /** How many bytes the file holds. */
    val size: Long

    /**
     * Reads at most [length] bytes from [position] into [into], from [at] on: how many it read, or
     * -1 at the end of the file.
     */
    fun read(position: Long, into: ByteArray, at: Int, length: Int): Int

    /**
     * The file from [start] on, as a stream, to be read through in turn: one on a server may ask
     * for what comes next before it's read. Closing the stream leaves the source open. A source
     * that delegates to another passes this on too, past a [read] of its own.
     */
    fun inputStream(start: Long = 0): InputStream = SourceInput(this, start)
}

/**
 * Fills [into] from [at] with the [length] bytes at [position], or fails if the file ends first.
 */
fun Source.readFully(position: Long, into: ByteArray, at: Int = 0, length: Int = into.size - at) {
    var done = 0
    while (done < length) {
        val read = read(position + done, into, at + done, length - done)
        if (read < 0) throw EOFException("The file ends before byte ${position + length}")
        done += read
    }
}

/**
 * The connection to a file's server was lost while reading it, or the server stopped answering in
 * time: nothing to do with the file, so its server's other files can't be read either.
 */
class ConnectionLost(message: String, cause: Throwable? = null) : IOException(message, cause)

/** At most [length] bytes from [position]: fewer only where the file ends. */
fun Source.bytesAt(position: Long, length: Int): ByteArray {
    val count = minOf(length.toLong(), (size - position).coerceAtLeast(0)).toInt()
    return ByteArray(count).also { readFully(position, it) }
}

/**
 * A file on the device, read where it's asked. One that isn't there fails with `java.nio`'s own.
 */
class FileSource(val file: File) : Source {
    private val channel = FileChannel.open(file.toPath())

    override val size: Long = channel.size()

    override fun read(position: Long, into: ByteArray, at: Int, length: Int): Int =
        channel.read(ByteBuffer.wrap(into, at, length), position)

    override fun close() = channel.close()
}

private class SourceInput(private val source: Source, private var position: Long) : InputStream() {
    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and BYTE
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val read = source.read(position, buffer, offset, length)
        if (read > 0) position += read
        return read
    }

    override fun skip(count: Long): Long {
        val skipped = count.coerceIn(0, (source.size - position).coerceAtLeast(0))
        position += skipped
        return skipped
    }
}

private const val BYTE = 0xFF
