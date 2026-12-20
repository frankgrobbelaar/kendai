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
 * Names in the order people number things: `page2` before `page10`. Numbers compare by value,
 * whichever script their digits are in, and the rest by letter, ignoring case. Names alike that
 * way, as "2" and "02" are, go the shorter first, then by character, so each has one place. Two
 * names are read side by side, a run of digits or of anything else at a time, and only as far as
 * the first runs that differ, as a sort compares each name many times: cutting each up whole by a
 * regular expression at every compare took most of a sort's time. It keeps nothing, so it can be
 * shared. Names are compared without the characters that show nothing but format the rest
 * ([Character.FORMAT]), as titles are ([alphabetical]), so one starting with a direction mark goes
 * among the rest, not after the letters; names alike without them go by them.
 */
internal val NaturalOrder: Comparator<String> = Comparator { a, b ->
    if (a == b) return@Comparator 0
    val order = naturalOrderOf(unformatted(a), unformatted(b))
    if (order != 0) order else naturalOrderOf(a, b)
}

/** Names in [NaturalOrder], as they're written. */
private fun naturalOrderOf(a: String, b: String): Int {
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        val x = a.substring(i, runEnd(a, i))
        val y = b.substring(j, runEnd(b, j))
        val order = compareRuns(x, y)
        if (order != 0) return order
        i += x.length
        j += y.length
    }
    // Alike as far as one goes: the one with fewer runs comes first.
    val runs = runsFrom(a, i) - runsFrom(b, j)
    return when {
        runs != 0 -> runs
        a.length != b.length -> a.length - b.length
        else -> a.compareTo(b)
    }
}

/**
 * Two runs of [NaturalOrder]'s. A number, whichever script it's in, goes where "0" to "9" do among
 * other characters, and no other character comes between those. Were an Arabic-Indic "٢" put by its
 * own character, after the letters, while it's less than "10", which is before them, there'd be no
 * one order for a sort to keep to, and it would throw.
 */
private fun compareRuns(x: String, y: String): Int {
    val xNumber = Character.isDigit(x.codePointAt(0))
    val yNumber = Character.isDigit(y.codePointAt(0))
    return when {
        xNumber && yNumber -> compareNumbers(x, y)
        xNumber -> "0".compareTo(y, ignoreCase = true)
        yNumber -> x.compareTo("0", ignoreCase = true)
        else -> x.compareTo(y, ignoreCase = true)
    }
}

/** Two runs of digits by their value, whichever script each is in: "٠٥" is 5. */
private fun compareNumbers(x: String, y: String): Int {
    var i = firstFigure(x)
    var j = firstFigure(y)
    // The one with more figures is more; alike in that, the first figure that differs says.
    var order = x.codePointCount(i, x.length) - y.codePointCount(j, y.length)
    while (order == 0 && i < x.length) {
        val xFigure = x.codePointAt(i)
        val yFigure = y.codePointAt(j)
        order = Character.getNumericValue(xFigure) - Character.getNumericValue(yFigure)
        i += Character.charCount(xFigure)
        j += Character.charCount(yFigure)
    }
    return order
}

/** Where the number in [digits] starts, past any zeros before it. */
private fun firstFigure(digits: String): Int {
    var at = 0
    while (at < digits.length) {
        val figure = digits.codePointAt(at)
        if (Character.getNumericValue(figure) != 0) break
        at += Character.charCount(figure)
    }
    return at
}

/**
 * Where the run of digits, or of anything else, that starts at [start] in [name] ends. It reads a
 * code point at a time, as a digit outside the BMP, as mathematical bold "𝟐", is two chars,
 * neither of which is a digit on its own.
 */
private fun runEnd(name: String, start: Int): Int {
    val digits = Character.isDigit(name.codePointAt(start))
    var end = start
    while (end < name.length) {
        val c = name.codePointAt(end)
        if (Character.isDigit(c) != digits) break
        end += Character.charCount(c)
    }
    return end
}

/** How many runs of digits, or of anything else, [name] has from [start]. */
private fun runsFrom(name: String, start: Int): Int {
    var runs = 0
    var at = start
    while (at < name.length) {
        at = runEnd(name, at)
        runs++
    }
    return runs
}

/**
 * Titles and names in the order people look them up: in their language's order of letters, accents
 * and case aside, so "Émile" is with the E's, and numbers by their value, whichever script their
 * digits are in; those alike so as [NaturalOrder] has them. Every number goes where "0" collates
 * among the rest, and before anything that collates as "0" does: Android's collator puts circled
 * and superscript numbers, as "③" and "²", among the digits, so were a number put by its own
 * digits, "③" would come before "4", which is before "21", which is before "③", and a sort would
 * throw.
 *
 * [collator], at primary strength, puts the letters in order: the language's own, but in tests. A
 * new one for each sort, as a collator isn't safe to share between threads, and nor is what it
 * keeps: each name's chunks and the keys its letters are collated by are worked out the first time
 * the name is compared and kept for the rest of the sort, rather than at each of its thousands of
 * compares.
 */
internal fun alphabetical(
    collator: Collator = Collator.getInstance().apply { strength = Collator.PRIMARY }
): Comparator<String> = Alphabetical(collator)

private class Alphabetical(private val collator: Collator) : Comparator<String> {
    private val cut = HashMap<String, List<Chunk>>()

    /** Where every number goes among the rest. */
    private val zero = collator.getCollationKey("0")

    /** A run of digits or of anything else in a name. */
    private inner class Chunk(val text: String) {
        val number = Character.isDigit(text.codePointAt(0))

        /** What the chunk's letters are collated by; made only if they're compared. */
        val letters: CollationKey by
            lazy(LazyThreadSafetyMode.NONE) { collator.getCollationKey(text) }
    }

    /**
     * [name] cut into its chunks, without the characters that show nothing but format the rest
     * ([Character.FORMAT]), as the direction mark or byte-order mark some books' details start
     * with: collated as nothing, one would put a title numbered after it before every other.
     */
    private fun chunksOf(name: String): List<Chunk> =
        cut.getOrPut(name) {
            val compared = unformatted(name)
            buildList {
                var at = 0
                while (at < compared.length) {
                    val end = runEnd(compared, at)
                    add(Chunk(compared.substring(at, end)))
                    at = end
                }
            }
        }

    override fun compare(a: String, b: String): Int {
        if (a == b) return 0
        val left = chunksOf(a)
        val right = chunksOf(b)
        for (i in 0 until minOf(left.size, right.size)) {
            val order = compareChunks(left[i], right[i])
            if (order != 0) return order
        }
        val sizes = left.size - right.size
        return if (sizes != 0) sizes else NaturalOrder.compare(a, b)
    }

    private fun compareChunks(x: Chunk, y: Chunk): Int =
        when {
            x.number && y.number -> compareNumbers(x.text, y.text)
            x.number -> compareNumberTo(y)
            y.number -> -compareNumberTo(x)
            else -> x.letters.compareTo(y.letters)
        }

    /** How a number compares to [other], which isn't one: as "0" does, but before it if alike. */
    private fun compareNumberTo(other: Chunk): Int =
        zero.compareTo(other.letters).takeIf { it != 0 } ?: -1
}

/**
 * [text] without the characters that show nothing but format the rest ([Character.FORMAT]): [text]
 * itself, as most names are, if it has none.
 */
private fun unformatted(text: String): String {
    var at = 0
    while (at < text.length) {
        val c = text.codePointAt(at)
        if (isFormat(c)) break
        at += Character.charCount(c)
    }
    if (at == text.length) return text
    return buildString(text.length) {
        append(text, 0, at)
        while (at < text.length) {
            val c = text.codePointAt(at)
            if (!isFormat(c)) appendCodePoint(c)
            at += Character.charCount(c)
        }
    }
}

private fun isFormat(c: Int) = Character.getType(c).toByte() == Character.FORMAT
