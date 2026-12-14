package io.github.frankgrobbelaar.kendai.cleanup

import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A cleaned-up comic, zipped as a CBZ at [to]: its pages, named by their number, [digits] digits
 * long, so they sort in order, then its ComicInfo.xml. Pictures are stored as they are, as they're
 * compressed already.
 */
internal class CbzWriter(to: File, private val digits: Int) : Closeable {
    private val zip = ZipOutputStream(BufferedOutputStream(FileOutputStream(to)))

    /** How many pages it has so far. */
    var count = 0
        private set

    /** Adds the picture in [bytes], with its [extension], as the next page. */
    fun add(bytes: ByteArray, extension: String) {
        count++
        val entry =
            ZipEntry("${count.toString().padStart(digits, '0')}.$extension").apply {
                method = ZipEntry.STORED
                size = bytes.size.toLong()
                compressedSize = bytes.size.toLong()
                crc = CRC32().apply { update(bytes) }.value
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
    }
}

/**
 * [xml], a comic's ComicInfo.xml, for the comic once it has [pages] pages: the page count said
 * again, and the list of its pages left out, as they've moved, been split or been left out.
 * Everything else, such as its series or whether it's read right to left, stays.
 */
internal fun comicInfoFor(xml: String, pages: Int): String =
    xml.replace(PAGE_LIST, "").replace(PAGE_COUNT, "<PageCount>$pages</PageCount>")

private val PAGE_LIST =
    Regex("""\s*<Pages\s*/>|\s*<Pages>.*?</Pages>""", RegexOption.DOT_MATCHES_ALL)
private val PAGE_COUNT = Regex("""<PageCount>\s*\d*\s*</PageCount>""")
