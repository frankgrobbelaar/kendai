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
     * PDFium's only ever handed a whole PDF, as nothing less is safe with it, and it can't be
     * stopped once it's reading. Reads that fail part-way it isn't made for: on some PDFs it stops
     * kendai over one, which can't be caught. Pieces of a PDF, with a filler where one wasn't read
     * yet, it takes for a damaged PDF and mends without end: it reads on through the file for where
     * a stream cut short stops, and unpacks the filler after a compressed one as copies of what
     * came before, which made one page millions of objects in gigabytes of memory. So a file on the
     * device is read where it is, and any other is read whole into memory first, a server's within
     * what a book's details may ask of it ([ReadAhead.whole]): PDFium, which serves one call at a
     * time across kendai, never waits on the network either. A server's PDF too big for that is cut
     * short ([ReadAhead.TooMuch]), to be completed from a copy of it read whole.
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
        return pdfium(PdfInput.InMemory((source as? ReadAhead ?: ReadAhead(source)).whole()))
    }

    /**
     * What the PDF [source] reads says of itself beyond what the library keeps, as [pdfium] reads
     * it: what its Subject says it's about, and how many pages it has. Nothing from a PDF on a
     * server, which would be read whole for it each time; once it's opened, its reader counts its
     * pages.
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

    private fun found(input: PdfInput, fallback: Details, cover: Boolean): Found =
        open(input).use { pdf ->
            Found(detailsOf(pdf, fallback), if (cover) coverOf(pdf) else null)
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
}

/** A PDF as PDFium's handed it: always the whole of it. */
internal sealed interface PdfInput {
    /** A file on the device, read where it is. */
    class OnDevice(val file: File) : PdfInput

    /** A PDF read whole into memory. */
    class InMemory(val bytes: ByteArray) : PdfInput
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
