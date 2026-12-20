package io.github.frankgrobbelaar.kendai.books

import android.util.Log
import io.github.frankgrobbelaar.kendai.convert.TextEncoding
import io.github.frankgrobbelaar.kendai.convert.TextRecoder
import io.github.frankgrobbelaar.kendai.convert.noSpace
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
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Opens plain-text guides for the guide reader, and for one read as a book
 * ([BookOpener.openAsBook]). Each is read through once for its [GuideIndex], which is kept in
 * [folder] by the guide's fingerprint, so it opens at once the next time; only those of the guides
 * read last are kept. A guide in UTF-16 or Shift-JIS ([copiedFrom]) is read from a copy in UTF-8,
 * made the first time and kept with its index, so the reader reads every guide as UTF-8,
 * Windows-1252 or DOS's code page; the guide itself is never changed. A guide has [mostLines] lines
 * at most, as its index has to fit in memory.
 */
class Guides(
    private val folder: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    private val mostLines: Int = linesFor(Runtime.getRuntime().maxMemory()),
) {
    // Indexes are kept, and the oldest let go, one guide at a time.
    private val keeping = Mutex()

    /**
     * Whether the index read through last was kept: once one isn't, as when there's no room left,
     * the next isn't said to be kept until one is.
     */
    @Volatile private var keptLast = true

    /**
     * The fingerprints of the guides being read through now, each as many times as it is: their
     * copies have no index till it's kept, and aren't swept away meanwhile ([keep]).
     */
    private val readingThrough = ConcurrentHashMap<String, Int>()

    /**
     * Opens the guide at [path], known by its [fingerprint]. The first time, it's read through,
     * which stops if the caller is cancelled: [onReading] hears it starts, and whether its index
     * can be kept, so it's only this once, and [onProgress] how far it's got, from 0 to 1.
     */
    suspend fun open(
        path: String,
        fingerprint: String,
        onReading: (keeps: Boolean) -> Unit = {},
        onProgress: (done: Float) -> Unit = {},
    ): Opening<Guide> {
        val file = File(path)
        val indexing = withContext(io) { indexing(file, fingerprint, onReading, onProgress) }
        val text =
            when (indexing) {
                is Opening.Failed -> return indexing
                is Opening.Ready -> indexing.book
            }
        // Opened even if the caller is cancelled meanwhile, so it has the guide to close again.
        return withContext(NonCancellable) {
            withContext(io) {
                try {
                    Opening.Ready(Guide(text.file, text.index, io))
                } catch (_: IOException) {
                    Opening.Failed(OpenFailure.Missing)
                }
            }
        }
    }

    private suspend fun indexing(
        file: File,
        fingerprint: String,
        onReading: (Boolean) -> Unit,
        onProgress: (Float) -> Unit,
    ): Opening<GuideText> =
        when {
            !file.isFile -> Opening.Failed(OpenFailure.Missing)
            // Its lines are found by where they start, which an Int has to be able to say.
            file.length() >= Int.MAX_VALUE -> Opening.Failed(OpenFailure.TooBig)
            else ->
                try {
                    Opening.Ready(indexOf(file, fingerprint, onReading, onProgress))
                } catch (e: NotAGuide) {
                    Opening.Failed(e.why)
                } catch (e: IOException) {
                    // No room left for its copy; or else gone, or not to be read, since the
                    // library found it.
                    Opening.Failed(if (e.noSpace) OpenFailure.NoSpace else OpenFailure.Missing)
                }
        }

    /**
     * The guide's text, the file itself or its copy in UTF-8, and its index: the one kept, if it's
     * still the text's, or else one made now, with the copy, if the guide needs one and has none
     * that's of the guide as it is.
     */
    private suspend fun indexOf(
        file: File,
        fingerprint: String,
        onReading: (Boolean) -> Unit,
        onProgress: (Float) -> Unit,
    ): GuideText {
        val kept = File(folder, "$fingerprint$INDEX")
        val copy = File(folder, "$fingerprint$COPY")
        // A copy says the guide was last changed when it was, once it's made.
        val copied = copy.isFile && copy.lastModified() == file.lastModified()
        val known = if (copied) copy else file
        keptIndex(kept, known)?.let {
            kept.setLastModified(clock())
            return GuideText(known, it)
        }
        onReading(canKeep())
        readingThrough.merge(fingerprint, 1, Int::plus)
        try {
            return readThrough(file, copy, copied, kept, onProgress)
        } finally {
            readingThrough.computeIfPresent(fingerprint) { _, count ->
                (count - 1).takeIf { it > 0 }
            }
        }
    }

    /**
     * Reads the guide in [file] through for its index, kept as [kept], from its [copy] in UTF-8 if
     * it's read from one, made now unless it's [copied] already, telling [onProgress] how far it's
     * got.
     */
    private suspend fun readThrough(
        file: File,
        copy: File,
        copied: Boolean,
        kept: File,
        onProgress: (Float) -> Unit,
    ): GuideText {
        val reading = currentCoroutineContext()
        val from = copiedFrom(file)
        // Making the copy takes the first share of the time.
        val share = if (from != null && !copied) COPY_SHARE else 0f
        if (from == null) {
            copy.delete()
        } else if (!copied) {
            // Not while an index is kept, which clears away what's half written.
            keeping.withLock {
                write(file, from, copy) { done ->
                    reading.ensureActive()
                    onProgress(share * done)
                }
            }
        }
        val text = if (from == null) file else copy
        val index =
            indexed(text, mostLines) { done ->
                reading.ensureActive()
                onProgress(share + (1 - share) * done)
            }
        keptLast =
            try {
                keeping.withLock { keep(index, kept) }
                true
            } catch (e: IOException) {
                // The guide opens all the same, as when there's no room left to keep its index,
                // and is read through again the next time. Only what went wrong is logged, not
                // the guide's name, nor what was said, which can name it.
                Log.w(TAG, "Couldn't keep a guide's index: ${e.javaClass.name}")
                false
            }
        return GuideText(text, index)
    }

    /**
     * Whether an index read through now can be kept, as far as can be told before: there's a folder
     * to keep it in, and the last one read through was kept, as one isn't once there's no room
     * left.
     */
    private fun canKeep(): Boolean =
        keptLast && (folder.isDirectory || folder.mkdirs()) && folder.canWrite()

    private fun keptIndex(kept: File, file: File): GuideIndex? {
        if (!kept.isFile) return null
        return try {
            DataInputStream(BufferedInputStream(FileInputStream(kept))).use {
                GuideIndex.read(it, file.length(), file.lastModified())
            }
        } catch (_: IOException) {
            // Damaged, from an older kendai, or of the guide before it changed: it's let go, and
            // made again.
            kept.delete()
            null
        }
    }

    /**
     * Keeps [index] as [kept], and only the indexes of the guides read last, and their copies: not
     * a copy without an index, as one whose guide was left as it was read through, unless it's
     * being read through now.
     */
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
        val indexes =
            files.filter { it.name.endsWith(INDEX) }.sortedByDescending { it.lastModified() }
        indexes.drop(KEPT).forEach { it.delete() }
        val wanted =
            indexes.take(KEPT).map { it.name.removeSuffix(INDEX) }.toSet() + readingThrough.keys
        files
            .filter { it.name.endsWith(COPY) && it.name.removeSuffix(COPY) !in wanted }
            .forEach { it.delete() }
    }

    /**
     * Writes the guide in [file], written in [from], to [copy] in UTF-8, telling [onCopied] how far
     * it's got, from 0 to 1, and onto the disk before it's named [copy], so a phone reset then
     * can't leave part of one. Then the copy says it was last changed when the guide was before it
     * was copied, as a copy of the guide as it is; but not if the guide's size or date changed as
     * it was copied, as a download still under way changes them, so it's copied again next time.
     */
    private fun write(file: File, from: TextEncoding, copy: File, onCopied: (Float) -> Unit) {
        folder.mkdirs()
        val part = File(folder, copy.name + PART)
        val modified = file.lastModified()
        val length = file.length()
        try {
            TextRecoder.write(file, from, part, onCopied)
            FileOutputStream(part, true).use { it.fd.sync() }
            Files.move(part.toPath(), copy.toPath(), StandardCopyOption.REPLACE_EXISTING)
            if (file.lastModified() == modified && file.length() == length) {
                copy.setLastModified(modified)
            }
        } finally {
            part.delete()
        }
    }

    /** What a guide is read from, its [file] itself or its copy in UTF-8, and its [index]. */
    private class GuideText(val file: File, val index: GuideIndex)

    private companion object {
        const val TAG = "Guides"
        const val INDEX = ".index"
        const val PART = ".part"
        const val COPY = ".utf8"

        /** How much of the time a guide is first read through for is making its copy. */
        const val COPY_SHARE = 0.5f

        /**
         * How many guides' indexes are kept: each takes 4 bytes for each of its guide's lines, 640
         * kilobytes for a guide of 160,000; and a guide in UTF-16 or Shift-JIS keeps its copy, up
         * to half as big again as the guide.
         */
        const val KEPT = 20

        /**
         * How many bytes of the memory kendai can have there are for each line of a guide: its
         * start takes 4 bytes of the index, so the index takes a sixteenth of the memory at most,
         * and about two sixteenths for the moment it grows. That's over 4 million lines in 256 MB,
         * where a long guide has a few hundred thousand.
         */
        const val MEMORY_PER_LINE = 64

        fun linesFor(memory: Long): Int =
            (memory / MEMORY_PER_LINE).coerceAtMost(Int.MAX_VALUE - 1L).toInt()
    }
}

/**
 * [file]'s index, made now: read through once for its lines, of which there are [mostLines] at
 * most, and again, a line at a time, for its sections, saying how far it's got, from 0 to 1, to
 * [onRead], which can stop it by throwing.
 */
internal fun indexed(
    file: File,
    mostLines: Int = Int.MAX_VALUE,
    onRead: (done: Float) -> Unit = {},
): GuideIndex {
    val length = file.length()
    val modified = file.lastModified()
    val scan =
        FileInputStream(file).use { input ->
            scanLines(input, mostLines) { read ->
                onRead(SCAN_SHARE * read / length.coerceAtLeast(1))
            }
        }
    // A guide that isn't UTF-8 is Windows-1252, unless it reads better in DOS's code page.
    val encoding =
        if (scan.encoding == GuideEncoding.Windows1252 && scan.beyondAscii) plainEncodingOf(file)
        else scan.encoding
    val starts = scan.starts
    val lines = starts.size - 1
    val finder = SectionFinder(lines, encoding)
    LineReader(file, starts::get, lines).use { reader ->
        var nextLine = PROGRESS_LINES
        var nextByte = PROGRESS_BYTES
        for (line in 0 until lines) {
            val at = starts[line]
            if (line >= nextLine || at >= nextByte) {
                onRead(SCAN_SHARE + (1 - SCAN_SHARE) * at / length.coerceAtLeast(1))
                nextLine = line + PROGRESS_LINES
                nextByte = at + PROGRESS_BYTES
            }
            val read = reader.read()
            finder.add(reader.bytes, read)
        }
    }
    val found = finder.finish()
    return GuideIndex(
        length = length,
        modified = modified,
        encoding = encoding,
        starts = scan.starts,
        columns = scan.columns,
        sections = found.sections,
        sectionsFrom = found.from,
        headings = found.headings,
        splits = scan.splits,
    )
}

/**
 * How much of the time reading a guide through takes is the first read, for its lines; the rest is
 * the second, for its sections.
 */
private const val SCAN_SHARE = 0.3f

/**
 * How many lines are read for its sections, or how many bytes of them, as long lines take longer,
 * between saying how far it's got, which can stop it.
 */
private const val PROGRESS_LINES = 4_096
private const val PROGRESS_BYTES = 1024 * 1024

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
     * Lines [from] until [to], counting from 0, as the reader shows them, but with their [tabs]
     * kept to be read aloud ([shownLine]). Throws an [IOException] if the file can't be read, or is
     * shorter than it was.
     */
    suspend fun lines(from: Int, to: Int, tabs: Boolean = false): List<String> =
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
                    tabs,
                )
            }
        }

    override fun close() {
        channel.close()
    }
}

/**
 * Whether [line] says something in words: a letter or a digit at least, as a rule across the page
 * or a picture drawn in symbols doesn't.
 */
internal fun hasWords(line: String): Boolean = line.any(Char::isLetterOrDigit)

/** Where each of a guide's lines starts in its file, counting lines from 0. */
internal fun interface LineStarts {
    fun startOf(line: Int): Int
}

/**
 * Reads a guide's [lines] lines in order from its [file], each from where [starts] says it starts
 * until the next does, into [bytes]: as a search reads it through, or the guide is read for its
 * sections.
 */
internal class LineReader(file: File, private val starts: LineStarts, private val lines: Int) :
    Closeable {
    private val input = DataInputStream(BufferedInputStream(FileInputStream(file), BLOCK))
    private var line = 0

    /** The line [read] last, line break and all, from its start. */
    var bytes = ByteArray(LONGEST_LINE)
        private set

    init {
        // A byte-order mark is no part of a line.
        input.readFully(ByteArray(starts.startOf(0)))
    }

    /**
     * Reads the next line into [bytes]: how many of them it is. Throws an [IOException] if it can't
     * be read.
     */
    fun read(): Int {
        check(line < lines) { "The guide has only $lines lines" }
        val length = starts.startOf(line + 1) - starts.startOf(line)
        if (length > bytes.size) bytes = ByteArray(length)
        input.readFully(bytes, 0, length)
        line++
        return length
    }

    override fun close() {
        input.close()
    }

    private companion object {
        const val BLOCK = 64 * 1024
    }
}
