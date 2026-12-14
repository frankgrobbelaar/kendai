package io.github.frankgrobbelaar.kendai.convert

import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.CodingErrorAction

/**
 * A plain-text guide written in an older encoding, written again in UTF-8: each letter as it reads
 * in the encoding it was written in, and its lines, and how each ends, as they are. A byte that
 * encoding has no letter for becomes U+FFFD, as the preview shows it. UTF-8 needs no byte-order
 * mark, so it has none, even if UTF-16 had one.
 */
internal object TextRecoder {
    /** Writes [source], written in [from], to [to] in UTF-8, telling [report] how far it got. */
    fun write(source: File, from: TextEncoding, to: File, report: (Float) -> Unit) {
        val decoder =
            from.charset
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
        val size = source.length().coerceAtLeast(1).toFloat()
        source.inputStream().use { file ->
            val counted = Counted(file) { read -> report(read / size) }
            InputStreamReader(counted, decoder).use { reader ->
                to.bufferedWriter(Charsets.UTF_8).use { writer ->
                    val letters = CharArray(BLOCK)
                    var count = reader.read(letters)
                    // A byte-order mark is no part of the text.
                    var start = if (count > 0 && letters[0] == BYTE_ORDER_MARK) 1 else 0
                    while (count >= 0) {
                        writer.write(letters, start, count - start)
                        start = 0
                        count = reader.read(letters)
                    }
                }
            }
        }
    }

    /** [input], telling [onRead] how many bytes of it have been read, after each read. */
    private class Counted(input: InputStream, private val onRead: (Long) -> Unit) :
        FilterInputStream(input) {
        private var read = 0L

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val count = super.read(b, off, len)
            if (count > 0) {
                read += count
                onRead(read)
            }
            return count
        }
    }

    private const val BLOCK = 64 * 1024
    private const val BYTE_ORDER_MARK = '\uFEFF'
}
