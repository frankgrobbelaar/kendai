package io.github.frankgrobbelaar.kendai.library

import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import io.github.frankgrobbelaar.kendai.books.Container
import io.github.frankgrobbelaar.kendai.books.pdfTitleOf
import io.github.frankgrobbelaar.kendai.files.FileSource
import io.github.frankgrobbelaar.kendai.files.ReadAhead
import io.github.frankgrobbelaar.kendai.files.Source
import io.legere.pdfiumandroid.PdfDocument
import io.legere.pdfiumandroid.PdfPage
import io.legere.pdfiumandroid.PdfiumCore
import io.legere.pdfiumandroid.api.Meta
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.roundToInt

/**
 * A PDF's details, read with PDFium, as the reader reads it: its own title and author, unless they
 * only name the file it was made from, and its first page as the cover.
 */
internal object PdfDetails {
    /**
     * The details of the PDF [source] reads, with its [cover] if it's wanted, as [pdfium] reads
     * them: PDFium itself but in tests, as it only runs on a phone.
     *
     * PDFium's never handed reads that can fail part-way: it isn't made for those, and on some PDFs
     * stops kendai over one, which can't be caught. A file on the device is read where it is; any
     * other is read whole into memory first, a server's within what a book's details may ask of it
     * ([ReadAhead.whole]), so PDFium, which serves one call at a time across kendai, never waits on
     * the network either; and a server's too big for that, in the pieces PDFium reads of it.
     */
    fun read(
        source: Source,
        fallback: Details,
        cover: Boolean = true,
        pdfium: (PdfInput) -> Found = { found(it, fallback, cover) },
    ): Found {
        // PDFium is only asked about what really is a PDF.
        if (Container.of(source) != Container.Pdf) return Found(fallback)
        if (source is FileSource) return pdfium(PdfInput.OnDevice(source.file))
        val file = source as? ReadAhead ?: ReadAhead(source)
        if (file.fitsWhole) return pdfium(PdfInput.InMemory(file.whole()))
        return inPieces(file, pdfium)
    }

    /**
     * What the PDF [source] reads says of itself beyond what the library keeps, as [pdfium] reads
     * it: what its Subject says it's about, and how many pages it has. Nothing from a PDF on a
     * server, which would be read for it, whole or in pieces, each time; once it's opened, its
     * reader counts its pages.
     */
    fun aboutOf(source: Source, pdfium: (PdfInput) -> About = ::aboutIn): About {
        if (source !is FileSource || Container.of(source) != Container.Pdf) return About()
        return pdfium(PdfInput.OnDevice(source.file))
    }

    private fun aboutIn(input: PdfInput): About =
        open(input).use { pdf -> aboutOf(pdf.getDocumentMeta(), pdf.getPageCount()) }

    /** What a PDF's [meta] says it's about, and its [pages], if it has any. */
    internal fun aboutOf(meta: Meta, pages: Int): About =
        About(description = descriptionOf(meta.subject.orEmpty()), pages = pages.takeIf { it > 0 })

    /**
     * The details [pdfium] reads of the PDF [file] from the pieces of it read from the server
     * ([PdfPieces]), read again with those it was short of, until a reading is short of none, so
     * they're the PDF's own. A PDF that takes more than [MOST_READINGS] readings, or more than its
     * details may ask of the server, is cut short ([ReadAhead.TooMuch]), as before, to be completed
     * from a copy of it read whole: but for its title and author, if a reading was short of no more
     * than its cover, which go without it. A reading draws the cover only once it's read the rest
     * whole ([found]).
     */
    private fun inPieces(file: ReadAhead, pdfium: (PdfInput) -> Found): Found {
        val pieces = PdfPieces(file)
        var withoutCover: Found? = null
        return try {
            repeat(MOST_READINGS) {
                val found =
                    try {
                        pdfium(PdfInput.InPieces(pieces))
                    } catch (expected: Exception) {
                        // A PDF short of a piece can look damaged to PDFium when it isn't.
                        if (pieces.whole) throw expected
                        null
                    }
                if (found != null && pieces.whole) return found
                if (found?.cover != null) withoutCover = Found(found.details)
                pieces.readMissed()
            }
            file.enough()
        } catch (e: ReadAhead.TooMuch) {
            withoutCover ?: throw e
        }
    }

    private fun found(input: PdfInput, fallback: Details, cover: Boolean): Found =
        open(input).use { pdf ->
            val details = detailsOf(pdf, fallback)
            // Not drawn from a reading short of a piece already, as it's read again.
            Found(details, if (cover && input.whole) coverOf(pdf) else null)
        }

    /** The PDF's title and author, and the authors that names, parted by semicolons. */
    private fun detailsOf(pdf: PdfDocument, fallback: Details): Details {
        val meta = pdf.getDocumentMeta()
        val author = meta.author?.trim().orEmpty()
        return fallback.copy(
            title = pdfTitleOf(meta.title) ?: fallback.title,
            author = author,
            authors = authorsIn(author, PDF_AUTHORS),
        )
    }

    private fun open(input: PdfInput): PdfDocument =
        when (input) {
            is PdfInput.OnDevice -> open(input.file)
            is PdfInput.InMemory -> PdfiumCore().newDocument(input.bytes)
            is PdfInput.InPieces -> PdfiumCore().newDocument(input.pieces)
        }

    /** Opens [file]; the document then owns the descriptor, and closes it. */
    private fun open(file: File): PdfDocument {
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        var document: PdfDocument? = null
        try {
            document = PdfiumCore().newDocument(descriptor)
            return document
        } finally {
            if (document == null) descriptor.close()
        }
    }

    /** The first page drawn [WIDTH] wide, as a JPEG; null for a PDF without pages. */
    private fun coverOf(pdf: PdfDocument): ByteArray? =
        pdf.openPage(0)?.use { page -> pdfPageJpeg(page, WIDTH) }

    private const val WIDTH = 480

    /** The most times PDFium reads a PDF on a server in pieces, as it's handed more of them. */
    const val MOST_READINGS = 12
}

/** A PDF as PDFium's handed it, whose reads never fail part-way. */
internal sealed interface PdfInput {
    /** Whether PDFium's been handed all it's read of the PDF. */
    val whole: Boolean
        get() = true

    /** A file on the device, read where it is. */
    class OnDevice(val file: File) : PdfInput

    /** A PDF read whole into memory. */
    class InMemory(val bytes: ByteArray) : PdfInput

    /** A PDF on a server, in the pieces read of it so far. */
    class InPieces(val pieces: PdfPieces) : PdfInput {
        override val whole: Boolean
            get() = pieces.whole
    }
}

/** [page] drawn [width] wide, as a JPEG. */
internal fun pdfPageJpeg(page: PdfPage, width: Int): ByteArray {
    val picture = drawPdfPage(page, width)
    try {
        val jpeg = ByteArrayOutputStream()
        picture.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, jpeg)
        return jpeg.toByteArray()
    } finally {
        picture.recycle()
    }
}

/**
 * [page] drawn [width] wide and as tall as its shape says, on white, as paper is: a page that
 * doesn't say its size is A4, and a sliver of one, at most three times [width] tall, is drawn
 * narrower rather than squashed.
 */
internal fun drawPdfPage(page: PdfPage, width: Int): Bitmap {
    val pageWidth = page.getPageWidthPoint()
    val pageHeight = page.getPageHeightPoint()
    val shape =
        if (pageWidth > 0 && pageHeight > 0) pageHeight.toFloat() / pageWidth
        else A4_HEIGHT.toFloat() / A4_WIDTH
    val wide = if (shape > MOST_TALL) (width * MOST_TALL / shape).roundToInt() else width
    val picture =
        createBitmap(
            wide.coerceAtLeast(1),
            (wide * shape).roundToInt().coerceIn(1, width * MOST_TALL),
        )
    picture.eraseColor(Color.WHITE)
    page.renderPageBitmap(picture, 0, 0, picture.width, picture.height, renderAnnot = true)
    return picture
}

private const val JPEG_QUALITY = 85
private const val MOST_TALL = 3

/** An A4 page's shape, for a page that doesn't say what size it is. */
private const val A4_WIDTH = 210
private const val A4_HEIGHT = 297
