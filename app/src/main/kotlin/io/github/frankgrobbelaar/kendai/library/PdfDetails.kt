package io.github.frankgrobbelaar.kendai.library

import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import io.github.frankgrobbelaar.kendai.books.Container
import io.github.frankgrobbelaar.kendai.books.pdfTitleOf
import io.legere.pdfiumandroid.PdfDocument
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

    /** The first page drawn [WIDTH] wide, on white, as a JPEG; null for a PDF without pages. */
    private fun coverOf(pdf: PdfDocument): ByteArray? =
        pdf.openPage(0)?.use { page ->
            val width = page.getPageWidthPoint()
            val height = page.getPageHeightPoint()
            val tall =
                if (width > 0 && height > 0) {
                    (WIDTH.toFloat() * height / width).roundToInt().coerceIn(1, WIDTH * 3)
                } else {
                    WIDTH * A4_HEIGHT / A4_WIDTH
                }
            val picture = createBitmap(WIDTH, tall)
            picture.eraseColor(Color.WHITE)
            page.renderPageBitmap(picture, 0, 0, WIDTH, tall, renderAnnot = true)
            val jpeg = ByteArrayOutputStream()
            picture.compress(Bitmap.CompressFormat.JPEG, QUALITY, jpeg)
            picture.recycle()
            jpeg.toByteArray()
        }

    private const val WIDTH = 480
    private const val QUALITY = 85

    /** An A4 page's shape, for a first page that doesn't say what size it is. */
    private const val A4_WIDTH = 210
    private const val A4_HEIGHT = 297
}
