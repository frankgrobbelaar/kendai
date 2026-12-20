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
    /**
     * The details of the comic [source] reads, with its [cover] if it's wanted; if it isn't, an
     * archive read front to back is read only as far as its ComicInfo.xml. [checkWanted] throws
     * once they're no longer wanted: it's checked between an archive's entries.
     */
    fun read(
        source: Source,
        fallback: Details,
        cover: Boolean = true,
        checkWanted: () -> Unit = {},
    ): Found =
        when (Container.of(source)) {
            Container.Zip ->
                try {
                    Zip.of(source).use { fromZip(it, fallback, cover) }
                } catch (_: IllegalArgumentException) {
                    // Names that aren't UTF-8, from an old ZIP made on Windows: libarchive reads
                    // them.
                    fromArchive(source, fallback, cover, checkWanted)
                } catch (_: ZipException) {
                    // Names Android refuses, such as "../page.jpg": libarchive reads them too.
                    fromArchive(source, fallback, cover, checkWanted)
                }
            Container.Rar,
            Container.SevenZip,
            Container.Tar -> fromArchive(source, fallback, cover, checkWanted)
            Container.Pdf,
            null -> Found(fallback)
        }

    /**
     * How many pages the comic [source] reads has, as its reader counts them, by its pictures: a
     * ZIP's from its list of files, wherever it is. Null for one in an archive read front to back,
     * as it would be gone through for them, a solid one unpacked whole, each time: its reader
     * counts them once it's opened, as it does a server's.
     */
    fun pagesOf(source: Source): Int? =
        if (Container.of(source) != Container.Zip) {
            null
        } else {
            try {
                Zip.of(source).use { zip -> zip.names.count(::isComicPage) }
            } catch (_: IllegalArgumentException) {
                // Read by libarchive, front to back, as an archive is.
                null
            } catch (_: ZipException) {
                null
            }
        }

    /** A ZIP's comic, its cover the page ComicInfo.xml marks as its front cover, or its first. */
    private fun fromZip(zip: Zip, fallback: Details, cover: Boolean): Found {
        val info = zip.names.find(::isComicInfo)?.let(zip::bytesOf)
        if (!cover) return Found(detailsOf(info, fallback))
        val pages = comicPagesOf(zip.names)
        val front = info?.let { comicFrontCoverOf(it) }
        val cover = (front?.let(pages::getOrNull) ?: pages.firstOrNull())?.let(zip::coverOf)
        return Found(detailsOf(info, fallback), cover)
    }

    /**
     * Goes through the archive once, keeping the first page in page order, wherever it is, if the
     * [cover] is wanted, and checking it's still wanted at each entry, as one in a solid archive
     * takes unpacking those before it.
     */
    private fun fromArchive(
        source: Source,
        fallback: Details,
        cover: Boolean,
        checkWanted: () -> Unit,
    ): Found {
        var first: String? = null
        var picture: ByteArray? = null
        var info: ByteArray? = null
        Libarchive.Reader.of(source).use { reader ->
            while ((cover || info == null) && reader.next()) {
                checkWanted()
                if (!reader.isFile) continue
                val name = reader.name
                if (isComicInfo(name) && info == null) {
                    info = reader.bytes()
                } else if (cover && isComicPage(name) && comesBefore(name, first)) {
                    first = name
                    picture = if (reader.size <= MAX_ENTRY_BYTES) reader.cover() else null
                }
            }
        }
        return Found(detailsOf(info, fallback), picture)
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
        val fields = info?.let { comicInfoOf(it) } ?: return fallback
        val number = fields["Number"].orEmpty().trim()
        val writers = fields["Writer"].orEmpty()
        return Details(
            title = comicTitleOf(fields) ?: fallback.title,
            author = writers,
            series = fields["Series"].orEmpty(),
            seriesIndex = seriesIndexOf(number),
            seriesNumber = seriesNumberOf(number),
            authors = authorsIn(writers, COMIC_AUTHORS),
            description = descriptionOf(fields["Summary"].orEmpty()),
            language = fields["LanguageISO"].orEmpty().trim(),
        )
    }
}
