package io.github.frankgrobbelaar.kendai.library

import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import io.github.frankgrobbelaar.kendai.books.Container
import io.github.frankgrobbelaar.kendai.books.pdfTitleOf
import io.legere.pdfiumandroid.PdfDocument
import io.legere.pdfiumandroid.PdfPage
import io.legere.pdfiumandroid.PdfiumCore
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.roundToInt

/**
 * A PDF's details, read with PDFium, as the reader reads it: its own title and author, unless they
 * only name the file it was made from, and its first page as the cover.
 */
internal object PdfDetails {
    fun read(file: File, fallback: Details): Found {
        // PDFium is only asked about what really is a PDF.
        if (Container.of(file) != Container.Pdf) return Found(fallback)
        return open(file).use { pdf ->
            val meta = pdf.getDocumentMeta()
            val details =
                fallback.copy(
                    title = pdfTitleOf(meta.title) ?: fallback.title,
                    author = meta.author?.trim().orEmpty(),
                )
            Found(details, coverOf(pdf))
        }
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
