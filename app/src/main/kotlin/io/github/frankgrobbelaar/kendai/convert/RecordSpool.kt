package io.github.frankgrobbelaar.kendai.convert

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * A Kindle book's pictures and fonts, kept in [file], in the job's folder, as they're made, and
 * read back one at a time as the book is written: a book of many big pictures would otherwise hold
 * them all in memory until the end. Whatever was in [file] before goes.
 */
internal class RecordSpool(file: File) : Closeable {
    private val data =
        RandomAccessFile(file, "rw").apply {
            try {
                setLength(0)
            } catch (e: IOException) {
                // Nothing else holds it to close it.
                close()
                throw e
            }
        }

    /** Where each record starts in the file, and where the last ends. */
    private val starts = mutableListOf(0L)

    /** How many records there are. */
    val size: Int
        get() = starts.size - 1

    /** Adds [bytes] as the next record, numbered from 0. */
    fun add(bytes: ByteArray): Int {
        data.seek(starts.last())
        data.write(bytes)
        starts += starts.last() + bytes.size
        return size - 1
    }

    /** The bytes of the record at [index], read back from the file. */
    operator fun get(index: Int): ByteArray {
        val bytes = ByteArray((starts[index + 1] - starts[index]).toInt())
        data.seek(starts[index])
        data.readFully(bytes)
        return bytes
    }

    override fun close() = data.close()
}
