package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.files.FileSource
import io.github.frankgrobbelaar.kendai.files.Source
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.text.CollationKey
import java.text.Collator
import java.util.zip.ZipFile
import org.readium.r2.shared.util.zip.compress.archivers.zip.ZipFile as StreamingZipFile
import org.readium.r2.shared.util.zip.jvm.SeekableByteChannel

/** The most of one entry kendai reads into memory: a cover or a package document, never more. */
internal const val MAX_ENTRY_BYTES = 16 * 1024 * 1024

/** A ZIP's files, as EPUBs and CBZ comics hold theirs. */
internal interface Zip : Closeable {
    /** The names of the files in it, without its folders. */
    val names: List<String>

    /**
     * The file called [name], or null if there's none. One bigger than [MAX_ENTRY_BYTES] fails,
     * whatever its header claims.
     */
    fun bytesOf(name: String): ByteArray?

    companion object {
        /**
         * The ZIP [source] reads: one on the device through Android's own reader; one on a server
         * through Readium's, which reads the directory at its end and then only the files asked
         * for.
         */
        fun of(source: Source): Zip =
            if (source is FileSource) DeviceZip(ZipFile(source.file)) else StreamedZip(source)
    }
}

/** The file called [name] as text, or null if there's none. */
internal fun Zip.textOf(name: String): String? = bytesOf(name)?.toString(Charsets.UTF_8)

/**
 * The file called [name] as a cover, or null if there's none, or it's too big to keep or can't be
 * read. A book without its cover keeps the rest of its details.
 */
internal fun Zip.coverOf(name: String): ByteArray? =
    try {
        bytesOf(name)
    } catch (_: IOException) {
        null
    }

/** An entry's bytes from [input], refusing more than [MAX_ENTRY_BYTES] of them. */
private fun entryOf(name: String, input: InputStream, expected: Long): ByteArray = input.use {
    val bytes = it.readUpTo(MAX_ENTRY_BYTES + 1, expected)
    if (bytes.size > MAX_ENTRY_BYTES) throw IOException("$name is too big to read")
    bytes
}

private class DeviceZip(private val zip: ZipFile) : Zip {
    override val names: List<String> =
        zip.entries().asSequence().filterNot { it.isDirectory }.map { it.name }.toList()

    override fun bytesOf(name: String): ByteArray? =
        zip.getEntry(name)?.let { entryOf(name, zip.getInputStream(it), it.size) }

    override fun close() = zip.close()
}

private class StreamedZip(source: Source) : Zip {
    private val zip =
        StreamingZipFile(
            SourceChannel(source),
            "book",
            "UTF8",
            /* useUnicodeExtraFields = */ true,
            /* ignoreLocalFileHeader = */ true,
        )

    override val names: List<String> =
        zip.entries.asSequence().filterNot { it.isDirectory }.map { it.name }.toList()

    override fun bytesOf(name: String): ByteArray? =
        zip.getEntry(name)?.let { entryOf(name, zip.getInputStream(it), it.size) }

    override fun close() = zip.close()
}

/** [source] as the channel Readium's ZIP reader reads through: read only, from anywhere. */
internal class SourceChannel(private val source: Source) : SeekableByteChannel {
    private var position = 0L

    override fun read(into: ByteBuffer): Int {
        val wanted = into.remaining()
        if (wanted == 0) return 0
        val bytes = ByteArray(wanted)
        val read = source.read(position, bytes, 0, wanted)
        if (read <= 0) return -1
        into.put(bytes, 0, read)
        position += read
        return read
    }

    override fun position(): Long = position

    override fun position(newPosition: Long): SeekableByteChannel = apply {
        require(newPosition >= 0) { "No byte at $newPosition, before the book's start" }
        position = newPosition
    }

    override fun size(): Long = source.size

    override fun write(from: ByteBuffer): Int = throw IOException("A book is only read")

    override fun truncate(size: Long): SeekableByteChannel =
        throw IOException("A book is only read")

    override fun isOpen(): Boolean = true

    // The source belongs to whoever opened it.
    override fun close() = Unit
}

/**
 * Up to [limit] bytes from the stream, fewer if it ends first. The bytes are kept in room that
 * grows as they come, starting from [expected], what a ZIP's entry says it holds, which may be
 * wrong.
 */
internal fun InputStream.readUpTo(limit: Int, expected: Long = -1): ByteArray {
    var bytes =
        ByteArray(if (expected in 0 until limit) expected.toInt() + 1 else minOf(limit, CHUNK))
    var read = 0
    while (read < limit) {
        if (read == bytes.size) bytes = bytes.copyOf(minOf(limit.toLong(), 2L * bytes.size).toInt())
        val got = read(bytes, read, bytes.size - read)
        if (got < 0) break
        read += got
    }
    return if (read == bytes.size) bytes else bytes.copyOf(read)
}

/** How much room [readUpTo] starts with when it isn't told what to expect. */
private const val CHUNK = 64 * 1024

/**
 * Names in the order people number things: `page2` before `page10`. Digits compare by value, the
 * rest by letter, ignoring case.
 */
internal val NaturalOrder: Comparator<String> = naturalOrderBy { a, b ->
    a.compareTo(b, ignoreCase = true)
}

/**
 * Titles and names in the order people look them up: in their language's order of letters, accents
 * and case aside, so "Émile" is with the E's, and numbers by their value; those alike so as
 * [NaturalOrder] has them. A new one for each sort, as a collator isn't safe to share between
 * threads, and nor is what it keeps: each name's chunks and the keys its letters are collated by
 * are worked out the first time the name is compared and kept for the rest of the sort, rather than
 * at each of its thousands of compares.
 */
internal fun alphabetical(): Comparator<String> = Alphabetical()

private class Alphabetical : Comparator<String> {
    private val collator = Collator.getInstance().apply { strength = Collator.PRIMARY }
    private val cut = HashMap<String, List<Chunk>>()

    /** A run of digits or of anything else in a name. */
    private inner class Chunk(text: String) {
        val digits = text.first().isDigit()

        /** A number as its digits without the zeros before them, which are what's compared. */
        val number = if (digits) text.trimStart('0') else ""

        /** What the chunk's letters are collated by; made only if they're compared. */
        val letters: CollationKey by
            lazy(LazyThreadSafetyMode.NONE) { collator.getCollationKey(text) }
    }

    private fun chunksOf(name: String): List<Chunk> =
        cut.getOrPut(name) { CHUNKS.findAll(name).map { Chunk(it.value) }.toList() }

    override fun compare(a: String, b: String): Int {
        if (a == b) return 0
        val left = chunksOf(a)
        val right = chunksOf(b)
        for (i in 0 until minOf(left.size, right.size)) {
            val x = left[i]
            val y = right[i]
            val order =
                if (x.digits && y.digits) {
                    compareValuesBy(x, y, { it.number.length }, { it.number })
                } else {
                    x.letters.compareTo(y.letters)
                }
            if (order != 0) return order
        }
        val sizes = left.size - right.size
        return if (sizes != 0) sizes else NaturalOrder.compare(a, b)
    }
}

/** Names in the order people number things, as [NaturalOrder], the rest by [letters]. */
internal fun naturalOrderBy(letters: Comparator<in String>): Comparator<String> =
    Comparator { a, b ->
        val left = chunksOf(a)
        val right = chunksOf(b)
        for (i in 0 until minOf(left.size, right.size)) {
            val x = left[i]
            val y = right[i]
            val order =
                if (x.first().isDigit() && y.first().isDigit()) {
                    compareValuesBy(x, y, { it.trimStart('0').length }, { it.trimStart('0') })
                } else {
                    letters.compare(x, y)
                }
            if (order != 0) return@Comparator order
        }
        left.size - right.size
    }

private val CHUNKS = Regex("\\d+|\\D+")

private fun chunksOf(name: String): List<String> = CHUNKS.findAll(name).map { it.value }.toList()
