package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.files.ReadAhead
import io.github.frankgrobbelaar.kendai.files.readFully
import io.legere.pdfiumandroid.api.PdfiumSource

/**
 * A PDF on a server too big to read whole for its details, handed to PDFium in the pieces it reads,
 * as PDFium's FPDFAvail functions would hand it them, which PdfiumAndroidKt doesn't reach. PDFium
 * reads only the pieces read from the server so far, and where it reads one that isn't, a filler it
 * gives up on at once, as in a damaged PDF: so it never waits on the server, nor has a read fail
 * part-way, which it isn't made for. The first read it was short of is read from the server between
 * its readings ([readMissed]), until a reading is short of nothing ([whole]).
 */
internal class PdfPieces(private val file: ReadAhead) : PdfiumSource {
    override val length: Long = file.size

    /** The pieces read from the server, by their place: [PIECE] bytes each, but the file's last. */
    private val held = HashMap<Long, ByteArray>()

    private val lastPiece = (length - 1) / PIECE

    /** The pieces of the first read PDFium was short of in its reading, if it was. */
    private var missed: LongRange? = null

    /** How many pieces a miss reads: twice as many each time one carries on from the last. */
    private var ahead = 1L

    /** The piece after the last ones read. */
    private var lastEnd = -1L

    /** Whether PDFium's reading has been short of nothing, so far. */
    val whole: Boolean
        get() = missed == null

    init {
        // Every reading starts with the file's start, its end, and the table of where its
        // objects are, which its end says where to find, most often at the end too.
        fetch(0L..0L)
        val tail = (length - TAIL).coerceAtLeast(0)
        fetch(tail / PIECE..lastPiece)
        tableIn(tail)?.let { table ->
            fetch(table / PIECE..if (length - table <= MOST_TABLE) lastPiece else table / PIECE)
        }
    }

    override fun read(position: Long, buffer: ByteArray, size: Int): Int {
        var done = 0
        var first = -1L
        var last = -1L
        while (done < size) {
            val here = position + done
            val piece = here / PIECE
            val from = (here % PIECE).toInt()
            val part = minOf(size - done, PIECE - from)
            val bytes = held[piece]
            if (bytes != null && from + part <= bytes.size) {
                bytes.copyInto(buffer, done, from, from + part)
            } else {
                buffer.fill(FILLER, done, done + part)
                if (first < 0) first = piece
                last = piece
            }
            done += part
        }
        if (first >= 0 && missed == null) missed = first..last
        return size
    }

    /** Reads the pieces PDFium's reading was first short of from the server, for its next. */
    fun readMissed() {
        val pieces = checkNotNull(missed) { "PDFium wasn't short of anything" }
        missed = null
        // A read carrying on from the last reads further ahead each time, as a long table's do.
        ahead = if (pieces.first == lastEnd) minOf(ahead * 2, MOST_AHEAD) else 1
        fetch(pieces.first..maxOf(pieces.last, minOf(pieces.first + ahead - 1, lastPiece)))
    }

    /** Kept as each reading's document closes it, for the next reading. */
    override fun close() = Unit

    /**
     * Reads [pieces] from the server, but those held already at either end; or, if they're more
     * than the server may still be asked for, fails with [ReadAhead.TooMuch] before even making
     * room for them, as a picture hundreds of megabytes big would take more memory than there is.
     */
    private fun fetch(pieces: LongRange) {
        var first = pieces.first
        var last = pieces.last
        while (first <= last && first in held) first++
        while (last >= first && last in held) last--
        if (first > last) return
        val start = first * PIECE
        val count = minOf((last + 1) * PIECE, length) - start
        if (!file.affords(count)) file.enough()
        val bytes = ByteArray(count.toInt())
        file.readFully(start, bytes)
        for (piece in first..last) {
            val from = ((piece - first) * PIECE).toInt()
            held[piece] = bytes.copyOfRange(from, minOf(from + PIECE, bytes.size))
        }
        lastEnd = last + 1
    }

    /**
     * Where the file's end, from [from] on, says the table of where its objects are starts, if it
     * says, within the file.
     */
    private fun tableIn(from: Long): Long? {
        val end = ByteArray((length - from).toInt()).also { read(from, it, it.size) }
        val text = String(end, Charsets.ISO_8859_1)
        val said = text.lastIndexOf(START_XREF)
        if (said < 0) return null
        val digits =
            text.substring(said + START_XREF.length).trimStart().takeWhile { it in '0'..'9' }
        return digits.take(MOST_DIGITS).toLongOrNull()?.takeIf { it < length }
    }

    private companion object {
        const val PIECE = 16 * 1024
        const val TAIL = 64L * 1024

        /** The most pieces a miss reads: 1 MB. */
        const val MOST_AHEAD = 64L

        /** The most of a table at the file's end read before PDFium asks for it: 4 MB. */
        const val MOST_TABLE = 4L * 1024 * 1024

        const val START_XREF = "startxref"
        const val MOST_DIGITS = 15

        /**
         * What a piece not read yet reads as: `>`, which can't start anything PDFium reads, so it
         * gives up on that at once. Zeros, which a PDF takes for spaces, kept it reading on and on.
         */
        const val FILLER = '>'.code.toByte()
    }
}
