package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.books.Container
import io.github.frankgrobbelaar.kendai.books.Libarchive
import io.github.frankgrobbelaar.kendai.books.comicFrontCoverOf
import io.github.frankgrobbelaar.kendai.books.comicInfoOf
import io.github.frankgrobbelaar.kendai.books.comicPagesOf
import io.github.frankgrobbelaar.kendai.books.comicTitleOf
import io.github.frankgrobbelaar.kendai.books.isComicInfo
import io.github.frankgrobbelaar.kendai.books.isComicPage
import io.github.frankgrobbelaar.kendai.files.Source
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipException

/**
 * A comic's details, from its `ComicInfo.xml` if it has one, and its first page as the cover, or
 * the page it marks as its front cover in a ZIP, whatever its archive: a ZIP is read where it needs
 * to be, and RAR, 7z and tar archives, which can only be read front to back, are gone through once.
 */
internal object ComicDetails {
    fun read(source: Source, fallback: Details): Found =
        when (Container.of(source)) {
            Container.Zip ->
                try {
                    Zip.of(source).use { fromZip(it, fallback) }
                } catch (_: IllegalArgumentException) {
                    // Names that aren't UTF-8, from an old ZIP made on Windows: libarchive reads
                    // them.
                    fromArchive(source, fallback)
                } catch (_: ZipException) {
                    // Names Android refuses, such as "../page.jpg": libarchive reads them too.
                    fromArchive(source, fallback)
                }
            Container.Rar,
            Container.SevenZip,
            Container.Tar -> fromArchive(source, fallback)
            Container.Pdf,
            null -> Found(fallback)
        }

    /** A ZIP's comic, its cover the page ComicInfo.xml marks as its front cover, or its first. */
    private fun fromZip(zip: Zip, fallback: Details): Found {
        val info = zip.names.find(::isComicInfo)?.let(zip::bytesOf)
        val pages = comicPagesOf(zip.names)
        val front = info?.let { comicFrontCoverOf(it.toString(Charsets.UTF_8)) }
        val cover = (front?.let(pages::getOrNull) ?: pages.firstOrNull())?.let(zip::coverOf)
        return Found(detailsOf(info, fallback), cover)
    }

    /** Goes through the archive once, keeping the first page in page order, wherever it is. */
    private fun fromArchive(source: Source, fallback: Details): Found {
        var first: String? = null
        var cover: ByteArray? = null
        var info: ByteArray? = null
        Libarchive.Reader.of(source).use { reader ->
            while (reader.next()) {
                if (!reader.isFile) continue
                val name = reader.name
                if (isComicInfo(name) && info == null) {
                    info = reader.bytes()
                } else if (isComicPage(name) && comesBefore(name, first)) {
                    first = name
                    cover = if (reader.size <= MAX_ENTRY_BYTES) reader.cover() else null
                }
            }
        }
        return Found(detailsOf(info, fallback), cover)
    }

    /** Whether the page called [name] comes before the [first] so far, as page order has it. */
    private fun comesBefore(name: String, first: String?): Boolean =
        first == null || NaturalOrder.compare(name, first) < 0

    private fun Libarchive.Reader.bytes(): ByteArray =
        ByteArrayOutputStream().also { copyTo(it, MAX_ENTRY_BYTES) }.toByteArray()

    /**
     * The current entry as a cover, or null if it's too big to keep, whatever its header claims, or
     * can't be read. A comic without its cover keeps the rest of its details, as a ZIP's does.
     */
    private fun Libarchive.Reader.cover(): ByteArray? =
        try {
            bytes()
        } catch (_: IOException) {
            null
        }

    private fun detailsOf(info: ByteArray?, fallback: Details): Details {
        val fields = info?.let { comicInfoOf(it.toString(Charsets.UTF_8)) } ?: return fallback
        val number = fields["Number"].orEmpty().trim()
        return Details(
            title = comicTitleOf(fields) ?: fallback.title,
            author = fields["Writer"].orEmpty(),
            series = fields["Series"].orEmpty(),
            seriesIndex = seriesIndexOf(number),
            seriesNumber = number,
        )
    }
}
