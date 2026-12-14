package io.github.frankgrobbelaar.kendai.convert

import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A comic zipped as a CBZ at [to]: its pages, named by their number, with enough digits for [most]
 * pages and never fewer than four, so they sort in order, then its ComicInfo.xml. Pictures are
 * stored as they are, as they're compressed already; a BMP, which isn't, is deflated.
 */
internal class CbzWriter(to: File, most: Int) : Closeable {
    private val zip = ZipOutputStream(BufferedOutputStream(FileOutputStream(to)))
    private val digits = maxOf(LEAST_DIGITS, most.toString().length)

    /** How many pages it has so far. */
    var count = 0
        private set

    /** Adds the picture in [bytes], with its [extension], as the next page. */
    fun add(bytes: ByteArray, extension: String) {
        count++
        val entry = ZipEntry("${count.toString().padStart(digits, '0')}.$extension")
        if (!extension.equals(BITMAP, ignoreCase = true)) {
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

    override fun close() = zip.close()

    private companion object {
        const val COMIC_INFO = "ComicInfo.xml"
        const val LEAST_DIGITS = 4

        /** The one picture a comic holds that isn't compressed. */
        const val BITMAP = "bmp"
    }
}
