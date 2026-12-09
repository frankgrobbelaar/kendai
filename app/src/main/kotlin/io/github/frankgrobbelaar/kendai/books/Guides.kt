package io.github.frankgrobbelaar.kendai.books

import android.util.Log
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Opens plain-text guides for the guide reader. Each is read through once for its [GuideIndex],
 * which is kept in [folder] by the guide's fingerprint, so it opens at once the next time; only
 * those of the guides read last are kept.
 */
class Guides(
    private val folder: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val indexing = Mutex()

    /** Opens the guide at [path], known by its [fingerprint]. */
    suspend fun open(path: String, fingerprint: String): Opening<Guide> =
        withContext(io) {
            val file = File(path)
            when {
                !file.isFile -> Opening.Failed(OpenFailure.Missing)
                // Its lines are found by where they start, which an Int has to be able to say.
                file.length() >= Int.MAX_VALUE -> Opening.Failed(OpenFailure.TooBig)
                else ->
                    try {
                        val index = indexing.withLock { indexOf(file, fingerprint) }
                        Opening.Ready(Guide(file, index, io))
                    } catch (e: NotAGuide) {
                        Opening.Failed(e.why)
                    } catch (_: IOException) {
                        // Gone, or not to be read, since the library found it.
                        Opening.Failed(OpenFailure.Missing)
                    }
            }
        }

    /** The guide's index: the one kept, if it's still the file's, or else one made now. */
    private fun indexOf(file: File, fingerprint: String): GuideIndex {
        val kept = File(folder, "$fingerprint$INDEX")
        keptIndex(kept, file)?.let {
            kept.setLastModified(clock())
            return it
        }
        val index = indexed(file)
        try {
            keep(index, kept)
        } catch (e: IOException) {
            // The guide opens all the same, and is read through again the next time.
            Log.w(TAG, "Couldn't keep ${file.name}'s index", e)
        }
        return index
    }

    private fun keptIndex(kept: File, file: File): GuideIndex? {
        if (!kept.isFile) return null
        val index =
            try {
                DataInputStream(BufferedInputStream(FileInputStream(kept))).use(GuideIndex::read)
            } catch (_: IOException) {
                // Damaged, or from an older kendai: it's made again.
                return null
            }
        return index.takeIf { it.length == file.length() && it.modified == file.lastModified() }
    }

    /** Keeps [index] as [kept], and only the indexes of the guides read last. */
    private fun keep(index: GuideIndex, kept: File) {
        folder.mkdirs()
        val part = File(folder, kept.name + PART)
        try {
            DataOutputStream(BufferedOutputStream(FileOutputStream(part))).use(index::write)
            Files.move(part.toPath(), kept.toPath(), StandardCopyOption.REPLACE_EXISTING)
            kept.setLastModified(clock())
        } finally {
            part.delete()
        }
        val files = folder.listFiles().orEmpty()
        files.filter { it.name.endsWith(PART) }.forEach { it.delete() }
        files
            .filter { it.name.endsWith(INDEX) }
            .sortedByDescending { it.lastModified() }
            .drop(KEPT)
            .forEach { it.delete() }
    }

    private companion object {
        const val TAG = "Guides"
        const val INDEX = ".index"
        const val PART = ".part"

        /** How many guides' indexes are kept: each is a few hundred kilobytes at most. */
        const val KEPT = 20
    }
}

/**
 * [file]'s index, made now: read through once for its lines, and again, a line at a time, for its
 * sections.
 */
internal fun indexed(file: File): GuideIndex {
    val length = file.length()
    val modified = file.lastModified()
    val scan = FileInputStream(file).use(::scanLines)
    val lines = scan.starts.size - 1
    val finder = SectionFinder(lines)
    LineReader(file, scan.encoding, scan.starts::get, lines).use { reader ->
        repeat(lines) { finder.add(reader.next()) }
    }
    val found = finder.finish()
    return GuideIndex(
        length = length,
        modified = modified,
        encoding = scan.encoding,
        starts = scan.starts,
        columns = scan.columns,
        sections = found.sections,
        sectionsFrom = found.from,
        headings = found.headings,
    )
}

/**
 * A guide open for reading: its text [file], and its [index]. Its lines are read from the file as
 * they're wanted, so the whole guide is never in memory at once. The caller closes it.
 */
class Guide
internal constructor(
    internal val file: File,
    val index: GuideIndex,
    private val io: CoroutineDispatcher,
) : Closeable {
    private val channel = FileChannel.open(file.toPath(), StandardOpenOption.READ)

    /**
     * Lines [from] until [to], counting from 0, as the reader shows them. Throws an [IOException]
     * if the file can't be read, or is shorter than it was.
     */
    suspend fun lines(from: Int, to: Int): List<String> =
        withContext(io) {
            val start = index.startOf(from)
            val bytes = ByteArray(index.startOf(to) - start)
            val buffer = ByteBuffer.wrap(bytes)
            while (buffer.hasRemaining()) {
                val read = channel.read(buffer, start.toLong() + buffer.position())
                if (read < 0) throw IOException("The guide is shorter than it was")
            }
            (from until to).map { line ->
                lineOf(
                    bytes,
                    index.startOf(line) - start,
                    index.endOf(line) - start,
                    index.encoding,
                )
            }
        }

    override fun close() {
        channel.close()
    }
}

/**
 * Reads a guide's [lines] lines in order from its [file], each from where [startOf] says it starts
 * until the next does, decoded with [encoding]: as a search reads it through, or the guide is read
 * for its sections.
 */
internal class LineReader(
    file: File,
    private val encoding: GuideEncoding,
    private val startOf: (Int) -> Int,
    private val lines: Int,
) : Closeable {
    private val input = DataInputStream(BufferedInputStream(FileInputStream(file), BLOCK))
    private var bytes = ByteArray(LONGEST_LINE)
    private var line = 0

    init {
        // A byte-order mark is no part of a line.
        input.readFully(ByteArray(startOf(0)))
    }

    /** The next line, as the reader shows it. Throws an [IOException] if it can't be read. */
    fun next(): String {
        check(line < lines) { "The guide has only $lines lines" }
        val length = startOf(line + 1) - startOf(line)
        if (length > bytes.size) bytes = ByteArray(length)
        input.readFully(bytes, 0, length)
        line++
        return lineOf(bytes, 0, length, encoding)
    }

    override fun close() {
        input.close()
    }

    private companion object {
        const val BLOCK = 64 * 1024
    }
}
