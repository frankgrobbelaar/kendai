package io.github.frankgrobbelaar.kendai.books

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import io.legere.pdfiumandroid.api.Size
import io.legere.pdfiumandroid.core.unlocked.PdfDocumentU
import io.legere.pdfiumandroid.core.unlocked.PdfiumCoreU
import io.legere.pdfiumandroid.suspend.PdfDocumentKt
import io.legere.pdfiumandroid.suspend.PdfiumCoreKt
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * A PDF, read with PDFium. PDFium does one thing at a time across the app, and a document mustn't
 * close while one of its pages is being drawn, so drawing and closing take turns, away from the
 * main thread: waiting for PDFium can take a while when the library is reading another PDF.
 */
internal class PdfBook
private constructor(
    private val document: PdfDocumentKt,
    override val title: String?,
    override val aspects: List<Float>,
    override val outline: List<OutlineEntry>,
) : PagedBook {
    private val turns = Mutex()
    private var closed = false

    override val pageCount: Int
        get() = aspects.size

    override val rightToLeft: Boolean? = null

    override suspend fun page(index: Int, maxWidth: Int, maxHeight: Int): Bitmap? {
        val (fittedWidth, fittedHeight) = fitted(aspects[index], maxWidth, maxHeight)
        val (width, height) = drawnSize(fittedWidth, fittedHeight)
        return draw(index, width, height, Rect(0, 0, width, height))
    }

    override suspend fun part(index: Int, width: Int, height: Int, part: Rect): Bitmap? =
        draw(index, width, height, part)

    /** Draws [part] of page [index] at [width] by [height], on white, as paper is. */
    private suspend fun draw(index: Int, width: Int, height: Int, part: Rect): Bitmap? =
        turns.withLock {
            if (closed) {
                null
            } else {
                withContext(Dispatchers.IO) {
                    document.openPage(index)?.use { page ->
                        pageBitmap(part.width(), part.height()).also { bitmap ->
                            bitmap.eraseColor(Color.WHITE)
                            page.renderPageBitmap(
                                bitmap,
                                startX = -part.left,
                                startY = -part.top,
                                drawSizeX = width,
                                drawSizeY = height,
                                renderAnnot = true,
                            )
                        }
                    }
                }
            }
        }

    override suspend fun close() {
        withContext(NonCancellable + Dispatchers.IO) {
            turns.withLock {
                if (!closed) {
                    closed = true
                    document.close()
                }
            }
        }
    }

    companion object {
        /** PDFium's sizes in points, a 72nd of an inch, as PDFs measure pages. */
        private const val POINTS = 72

        /**
         * Opens [file]. Throws PDFium's password exception for a PDF locked with a password, and an
         * IOException for one that's damaged.
         */
        suspend fun open(file: File): PdfBook {
            val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            var document: PdfDocumentKt? = null
            var book: PdfBook? = null
            try {
                val opened = PdfiumCoreKt(Dispatchers.IO).newDocument(descriptor)
                document = opened
                val sizes = opened.getPageSizes(POINTS)
                book =
                    PdfBook(
                        document = opened,
                        title = pdfTitleOf(opened.getDocumentMeta().title),
                        aspects = sizes.map(::aspectOf),
                        outline = outlineOf(file, sizes.size),
                    )
                return book
            } finally {
                // Whatever stopped it opening, it's closed again; a document closes its descriptor.
                if (book == null) document?.close() ?: descriptor.close()
            }
        }

        /**
         * A page's width over its height, kept to shapes a screen can lay out: a page that doesn't
         * say its size is A4, and a sliver of one is drawn as wide as one 20 times as tall.
         */
        private fun aspectOf(size: Size): Float =
            if (size.width > 0 && size.height > 0) {
                (size.width.toFloat() / size.height).coerceIn(1 / MOST_SLENDER, MOST_SLENDER)
            } else {
                A4
            }

        /**
         * [file]'s outline, deepest last, without lines that go nowhere in it. PdfiumAndroidKt's
         * own walk goes round for ever in an outline whose lines lead back to each other, as a
         * damaged PDF's can, so the PDF is opened again through PDFium's core and walked here, each
         * line once, taking PDFium's turn as PdfiumAndroidKt does.
         */
        private suspend fun outlineOf(file: File, pages: Int): List<OutlineEntry> =
            withContext(Dispatchers.IO) {
                PdfiumCoreU.lock.withLockBlocking {
                    val descriptor =
                        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                    val document =
                        try {
                            PdfiumCoreU().newDocument(descriptor)
                        } catch (e: IOException) {
                            descriptor.close()
                            throw e
                        }
                    // Closing the document closes its descriptor.
                    document.use { walkOutline(it, pages) }
                }
            }

        private fun walkOutline(document: PdfDocumentU, pages: Int): List<OutlineEntry> {
            val native = document.nativeFactory.getNativeDocument()
            val pointer = document.mNativeDocPtr
            val entries = mutableListOf<OutlineEntry>()
            val seen = HashSet<Long>()
            fun add(first: Long, depth: Int) {
                var mark = first
                while (mark != 0L && seen.add(mark) && entries.size < MOST_LINES) {
                    val title = native.getBookmarkTitle(mark).trim()
                    val page = native.getBookmarkDestIndex(pointer, mark)
                    if (title.isNotEmpty() && page in 0 until pages) {
                        entries += OutlineEntry(title, depth, page.toInt())
                    }
                    if (depth + 1 < DEEPEST) {
                        add(native.getFirstChildBookmark(pointer, mark), depth + 1)
                    }
                    mark = native.getSiblingBookmark(pointer, mark)
                }
            }
            add(native.getFirstChildBookmark(pointer, 0L), depth = 0)
            return entries
        }

        /** An A4 page's shape, for a page that doesn't say what size it is. */
        private const val A4 = 210f / 297f

        /** How many times taller than wide, or wider than tall, a page is laid out at most. */
        private const val MOST_SLENDER = 20f

        /** The deepest an outline goes, as PdfiumAndroidKt has it, and the most lines it has. */
        private const val DEEPEST = 16
        private const val MOST_LINES = 10_000
    }
}

/**
 * A PDF's own title, unless it's blank or only names a file, as word processors often leave it
 * ("Microsoft Word - report.docx"); the book is then known by its file's name.
 */
internal fun pdfTitleOf(title: String?): String? =
    title?.trim()?.takeUnless {
        it.isEmpty() || it.equals(UNTITLED, ignoreCase = true) || FILE_NAME.matches(it)
    }

private const val UNTITLED = "untitled"
private val FILE_NAME =
    Regex(".*\\.(docx?|odt|rtf|txt|pdf|indd|qxp|pages|pptx?|xlsx?|tex)", RegexOption.IGNORE_CASE)
