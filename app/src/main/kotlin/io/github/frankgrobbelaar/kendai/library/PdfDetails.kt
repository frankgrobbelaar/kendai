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
import io.github.frankgrobbelaar.kendai.files.readFully
import io.legere.pdfiumandroid.PdfDocument
import io.legere.pdfiumandroid.PdfPage
import io.legere.pdfiumandroid.PdfiumCore
import io.legere.pdfiumandroid.api.PdfiumSource
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

/**
 * A PDF's details, read with PDFium, as the reader reads it: its own title and author, unless they
 * only name the file it was made from, and its first page as the cover.
 */
internal object PdfDetails {
    /** The details of the PDF [source] reads, with its [cover] if it's wanted. */
    fun read(source: Source, fallback: Details, cover: Boolean = true): Found {
        // PDFium is only asked about what really is a PDF.
        if (Container.of(source) != Container.Pdf) return Found(fallback)
        return when (source) {
            is FileSource -> open(source.file).use { found(it, fallback, cover) }
            is ReadAhead -> fromServer(source, fallback, cover)
            else -> open(source).use { found(it, fallback, cover) }
        }
    }

    private fun found(pdf: PdfDocument, fallback: Details, cover: Boolean) =
        Found(detailsOf(pdf, fallback), if (cover) coverOf(pdf) else null)

    /**
     * PDFium holds a lock the reader needs while it reads, so a PDF on a server is read from memory
     * only, never waiting on the network: its start and end, where most of what PDFium wants is,
     * first, then whatever else it turns out to need. The cover can take far more than the title
     * and author, which are kept if it's too much.
     */
    private fun fromServer(source: ReadAhead, fallback: Details, cover: Boolean): Found {
        source.fetch(0, ENDS)
        source.fetch((source.size - ENDS).coerceAtLeast(0), ENDS)
        val details = source.fromHeld { held -> open(held).use { detailsOf(it, fallback) } }
        if (!cover) return Found(details)
        val picture =
            try {
                source.fromHeld { held -> open(held).use { coverOf(it) } }
            } catch (_: ReadAhead.TooMuch) {
                null
            }
        return Found(details, picture)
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

    /** Opens the PDF [source] reads. */
    private fun open(source: Source): PdfDocument = PdfiumCore().newDocument(PdfFeed(source))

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

    /** How much of a server PDF's start and end is read before PDFium opens it. */
    private const val ENDS = 1024 * 1024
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

/**
 * [source] as PDFium reads it: a read that fails is no bytes, as PDFium has it, however it fails,
 * as PDFium's native code can't be handed an exception.
 */
internal class PdfFeed(private val source: Source) : PdfiumSource {
    override val length: Long = source.size

    override fun read(position: Long, buffer: ByteArray, size: Int): Int =
        try {
            source.readFully(position, buffer, 0, size)
            size
        } catch (_: IOException) {
            0
        } catch (_: RuntimeException) {
            0
        }

    // The source belongs to whoever opened it.
    override fun close() = Unit
}
