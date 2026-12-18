package io.github.frankgrobbelaar.kendai.convert

import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A comic zipped as a CBZ at [to]: its pages, named by their number, with enough digits for [most]
 * pages and never fewer than four, so they sort in order, then its ComicInfo.xml, or the other
 * files it holds as they were. Pictures are stored as they are, as they're compressed already,
 * unless they deflate a tenth smaller, as some JPEGs deflate by half; a BMP, which isn't
 * compressed, is deflated, as is everything else.
 */
internal class CbzWriter(to: File, most: Int) : Closeable {
    private val zip = ZipOutputStream(BufferedOutputStream(FileOutputStream(to)))
    private val digits = maxOf(LEAST_DIGITS, most.toString().length)

    /** How many pages it has so far. */
    var count = 0
        private set

    /** The paths of the [extra] files so far, as a ZIP holds one file at each. */
    private val extras = mutableSetOf<String>()

    /** Adds the picture in [bytes], with its [extension], as the next page. */
    fun add(bytes: ByteArray, extension: String) {
        count++
        val entry = ZipEntry("${count.toString().padStart(digits, '0')}.$extension")
        if (!isDeflated(bytes, extension)) {
            entry.method = ZipEntry.STORED
            entry.size = bytes.size.toLong()
            entry.compressedSize = bytes.size.toLong()
            entry.crc = CRC32().apply { update(bytes) }.value
        }
        zip.putNextEntry(entry)
        zip.write(bytes)
        zip.closeEntry()
    }

    /** Adds [xml] as the comic's ComicInfo.xml. */
    fun comicInfo(xml: String) {
        zip.putNextEntry(ZipEntry(COMIC_INFO))
        zip.write(xml.toByteArray())
        zip.closeEntry()
    }

    /**
     * Adds a file the comic holds besides its pages, at its own [path], as [copy] writes it; a
     * second file at the same path is left out. No page's path is one, as pages are named by their
     * number.
     */
    fun extra(path: String, copy: (OutputStream) -> Unit) {
        if (!extras.add(path)) return
        zip.putNextEntry(ZipEntry(path))
        copy(zip)
        zip.closeEntry()
    }

    override fun close() = zip.close()

    companion object {
        /**
         * How many bytes the picture in [bytes], with its [extension], takes up as a page of a CBZ:
         * as many as it deflates to, if it's deflated, or its own.
         */
        fun sizeInCbz(bytes: ByteArray, extension: String): Long =
            if (isDeflated(bytes, extension)) deflatedSize(bytes) else bytes.size.toLong()

        private const val COMIC_INFO = "ComicInfo.xml"
        private const val LEAST_DIGITS = 4

        /** The one picture a comic holds that isn't compressed. */
        private const val BITMAP = "bmp"

        /** How much of a picture's start is deflated to see if it's worth deflating: 64 KB. */
        private const val SAMPLE = 64 * 1024

        /** The most a picture's start can deflate to, of its size, for it to be deflated. */
        private const val WORTH_IT = 0.9
        private const val BUFFER = 8 * 1024

        /** Whether the picture in [bytes], with its [extension], is deflated in a CBZ. */
        private fun isDeflated(bytes: ByteArray, extension: String): Boolean =
            extension.equals(BITMAP, ignoreCase = true) || deflatesSmaller(bytes)

        /**
         * Whether [bytes], a picture, deflate a tenth smaller or more, as far as their start says:
         * most pictures don't, so it's quick to find out, deflating only so much of the start, and
         * only until it's no longer worth it.
         */
        private fun deflatesSmaller(bytes: ByteArray): Boolean {
            val sample = minOf(bytes.size, SAMPLE)
            val most = (sample * WORTH_IT).toLong()
            val deflater = Deflater(Deflater.BEST_SPEED)
            try {
                deflater.setInput(bytes, 0, sample)
                deflater.finish()
                val buffer = ByteArray(BUFFER)
                while (!deflater.finished()) {
                    deflater.deflate(buffer)
                    if (deflater.bytesWritten > most) return false
                }
                return true
            } finally {
                deflater.end()
            }
        }

        /** How many bytes [bytes] deflate to as a ZIP deflates them, without zlib's wrapper. */
        private fun deflatedSize(bytes: ByteArray): Long {
            val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
            try {
                deflater.setInput(bytes)
                deflater.finish()
                val buffer = ByteArray(BUFFER)
                while (!deflater.finished()) deflater.deflate(buffer)
                return deflater.bytesWritten
            } finally {
                deflater.end()
            }
        }
    }
}
