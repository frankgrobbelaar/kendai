package io.github.frankgrobbelaar.kendai.cleanup

import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.EditEntity
import io.github.frankgrobbelaar.kendai.library.authorSeparatorOf
import io.github.frankgrobbelaar.kendai.library.authorsIn
import io.github.frankgrobbelaar.kendai.library.authorsOfLine
import io.github.frankgrobbelaar.kendai.library.matchKeyOf
import java.io.File
import java.util.zip.CRC32
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The details Clean up writes into a book's file, as the user changed them: each that's null stays
 * as the file has it. The [author] is the one kendai shows: an EPUB's or an FB2's first, or a
 * comic's or a PDF's whole line; [others] are an EPUB's or an FB2's other authors, which Edit
 * details changes with the first.
 */
@Serializable
data class NewDetails(
    val title: String? = null,
    val author: String? = null,
    val series: NewSeries? = null,
    val cover: NewCover? = null,
    val others: List<String>? = null,
) {
    /** Whether it changes nothing. */
    val none: Boolean
        get() = title == null && author == null && series == null && cover == null && others == null

    /**
     * What's left of [edit], the details the user edited in kendai of a book these were written
     * into, in [format], once its file says them: kept, they'd hide what's written into it later.
     * What the format had no room for stays, as does a title, author or series edited again since.
     * A cover written takes the place of one kept in kendai.
     */
    fun leftOf(edit: EditEntity, format: BookFormat): EditEntity {
        val authors = writtenAuthors(format)
        val name = series?.name
        val number = series?.number
        return edit.copy(
            title = edit.title?.takeUnless { it == title },
            author =
                edit.author?.takeUnless { line ->
                    authors != null &&
                        keysOf(authorsOfLine(line).map { it.name }) == keysOf(authors)
                },
            series = edit.series?.takeUnless { it == name },
            seriesNumber =
                edit.seriesNumber?.takeUnless {
                    number != null && it.replace(',', '.') == number.replace(',', '.')
                },
            cover = edit.cover?.takeUnless { cover != null },
        )
    }

    /** Every author written, in [format], or null if they weren't. */
    private fun writtenAuthors(format: BookFormat): List<String>? {
        val first = author ?: return null
        return if (others != null) listOf(first) + others
        else authorsIn(first, authorSeparatorOf(format)).map { it.name }
    }
}

private fun keysOf(names: List<String>) = names.map(::matchKeyOf)

/**
 * A book's series: its [name], and the book's [number] in it, such as "2", "2.5" or, in a comic,
 * "1A". Each that's null stays as the file has it, and a blank one is taken away: a blank name
 * takes the whole series, number and all. A number is written only into a series the book has, or
 * is given.
 */
@Serializable data class NewSeries(val name: String? = null, val number: String? = null)

/** A book's new cover. */
@Serializable
sealed interface NewCover {
    /** One of a comic's own pages, by its [index] among them, from 0, which stays where it is. */
    @Serializable @SerialName("page") data class Page(val index: Int) : NewCover

    /** A picture from the device, a JPEG or a PNG, kept in [file] until the job's done. */
    @Serializable @SerialName("picture") data class Picture(val file: String) : NewCover
}

/** Where a book's new cover comes from: one of its pages, or a picture from the device. */
enum class CoverSource {
    Page,
    Picture,
}

/** How a format numbers a book in its series. */
enum class SeriesNumbers {
    /** As numbers, 2 or 2.5, or -1, as EPUB does. */
    Decimal,

    /** In whole numbers, as FB2's schema has them. */
    Whole,

    /** In any short text, 1A, ½ or Annual, as ComicInfo.xml does. */
    Text,
}

/**
 * The details a book's format has a sound place for in its file, so Clean up offers only those:
 * every format's title and authors, each written [apart], as EPUB and FB2 write them, or on one
 * line; a series in EPUB, FB2 and a comic's ComicInfo.xml, each numbering a book in it in its own
 * way, its [numbers]; and a [cover], a picture from the device for EPUB and FB2, or one of a
 * comic's pages. A PDF has no place for a series or a cover.
 */
data class DetailsOffer(
    val series: Boolean,
    val cover: CoverSource?,
    val numbers: SeriesNumbers = SeriesNumbers.Decimal,
    val apart: Boolean = false,
) {
    companion object {
        /** What a book in [format] can have written into it, or null for nothing. */
        fun of(format: BookFormat?): DetailsOffer? =
            when (format) {
                BookFormat.Epub ->
                    DetailsOffer(series = true, cover = CoverSource.Picture, apart = true)
                BookFormat.Fb2 ->
                    DetailsOffer(
                        series = true,
                        cover = CoverSource.Picture,
                        numbers = SeriesNumbers.Whole,
                        apart = true,
                    )
                BookFormat.Cbz ->
                    DetailsOffer(
                        series = true,
                        cover = CoverSource.Page,
                        numbers = SeriesNumbers.Text,
                    )
                BookFormat.Pdf -> DetailsOffer(series = false, cover = null)
                // A CBR, CB7 or CBT can't be written as it is, only converted to a CBZ, and a
                // Kindle book or a document has no details of its own kendai can write.
                else -> null
            }
    }
}

/** A picture to be a book's cover: its [bytes], a JPEG or a PNG, written as they are. */
internal class CoverPicture(val bytes: ByteArray) {
    /** Whether it's a PNG; otherwise it's a JPEG. */
    val png: Boolean = isPng(bytes)

    val mediaType: String
        get() = if (png) "image/png" else "image/jpeg"

    val extension: String
        get() = if (png) "png" else "jpg"

    /** A name for it no other file's likely to have, from its bytes: `kendai-cover-1a2b3c4d`. */
    val name: String
        get() = "kendai-cover-%08x".format(CRC32().apply { update(bytes) }.value)

    companion object {
        /**
         * The picture [cover] is, if it's one, read from its file, and made smaller if it's big.
         */
        fun of(cover: NewCover?): CoverPicture? =
            (cover as? NewCover.Picture)?.let {
                CoverPicture(fittedCover(File(it.file).readBytes()))
            }

        /** Whether [bytes] are a PNG's, by its signature. */
        fun isPng(bytes: ByteArray): Boolean =
            bytes.size >= PNG.size && PNG.indices.all { bytes[it] == PNG[it] }

        /** Whether [bytes] are a JPEG's, by its first marker. */
        fun isJpeg(bytes: ByteArray): Boolean =
            bytes.size >= JPEG.size && JPEG.indices.all { bytes[it] == JPEG[it] }

        private val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        private val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
    }
}

/** Writes a book's details into its file, each format its own way. */
internal object DetailsWriter {
    /** Whether it writes into a book in [format] as it is, not one Clean up makes. */
    fun writes(format: BookFormat): Boolean =
        format == BookFormat.Epub ||
            format == BookFormat.Fb2 ||
            format == BookFormat.Cbz ||
            format == BookFormat.Pdf

    /**
     * Writes [details] into [source], a book in [format], as a new book at [to], with any scratch
     * files in [scratch], telling [progress] how far it's got.
     */
    fun write(
        source: File,
        format: BookFormat,
        details: NewDetails,
        to: File,
        scratch: File,
        progress: (Float) -> Unit = {},
    ) {
        check(!details.none) { "Nothing to write into ${source.name}" }
        when (format) {
            BookFormat.Epub -> EpubDetailsWriter.write(source, details, to, progress = progress)
            BookFormat.Fb2 -> Fb2DetailsWriter.write(source, details, to, progress)
            BookFormat.Cbz -> CbzDetailsWriter.write(source, details, to, progress)
            BookFormat.Pdf -> PdfDetailsWriter.write(source, details, to, scratch)
            else -> error("Kendai can't write details into a ${format.label}")
        }
    }
}
