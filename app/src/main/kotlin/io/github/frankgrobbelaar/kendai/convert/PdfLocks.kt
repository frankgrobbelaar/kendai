package io.github.frankgrobbelaar.kendai.convert

import android.os.ParcelFileDescriptor
import io.github.frankgrobbelaar.kendai.books.Container
import io.legere.pdfiumandroid.PdfDocument
import io.legere.pdfiumandroid.PdfiumCore
import io.legere.pdfiumandroid.api.PdfPasswordException
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Whether a PDF opens, so converting one locked with a password can ask for it first. */
fun interface PdfLocks {
    /**
     * Whether the file at [path] opens with [password], or without one if it's null: false only for
     * a PDF locked with another. A file that isn't a PDF, has gone or is damaged opens, as far as
     * this goes, as its job says what's wrong with it.
     */
    suspend fun opens(path: String, password: String?): Boolean
}

/** PDFium's answer, as the converter opens the PDF. */
object PdfiumLocks : PdfLocks {
    override suspend fun opens(path: String, password: String?): Boolean =
        withContext(Dispatchers.IO) {
            val file = File(path)
            try {
                // PDFium is only asked about what really is a PDF.
                if (Container.of(file) == Container.Pdf) open(file, password).close()
                true
            } catch (_: PdfPasswordException) {
                false
            } catch (_: IOException) {
                true
            }
        }

    /** [file] opened with [password]: the document closes its descriptor once it's open. */
    private fun open(file: File, password: String?): PdfDocument =
        openedFrom(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)) {
            PdfiumCore().newDocument(it, password)
        }
}

/**
 * What [open] makes of [descriptor], which keeps it, as a PDF's document does; if [open] fails, in
 * whatever way, the descriptor is closed, so a PDF that can't be opened doesn't keep its file open
 * until it's collected, each time it's tried.
 */
internal inline fun <T> openedFrom(
    descriptor: ParcelFileDescriptor,
    open: (ParcelFileDescriptor) -> T,
): T {
    var opened = false
    try {
        return open(descriptor).also { opened = true }
    } finally {
        if (!opened) descriptor.close()
    }
}
