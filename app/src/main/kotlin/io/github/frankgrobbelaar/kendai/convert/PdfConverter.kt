package io.github.frankgrobbelaar.kendai.convert

import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import io.github.frankgrobbelaar.kendai.books.Container
import io.github.frankgrobbelaar.kendai.books.pdfOutlineOf
import io.github.frankgrobbelaar.kendai.books.pdfTitleOf
import io.github.frankgrobbelaar.kendai.library.BookDetails
import io.github.frankgrobbelaar.kendai.library.PDF_AUTHORS
import io.github.frankgrobbelaar.kendai.library.authorsIn
import io.github.frankgrobbelaar.kendai.library.drawPdfPage
import io.github.frankgrobbelaar.kendai.library.pdfPageJpeg
import io.legere.pdfiumandroid.PdfDocument
import io.legere.pdfiumandroid.PdfPage
import io.legere.pdfiumandroid.PdfiumCore
import io.legere.pdfiumandroid.api.PdfPasswordException
import io.legere.pdfiumandroid.core.unlocked.PdfiumCoreU
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Converts a PDF into an EPUB, roughly, as its text without its layout: paragraphs and headings in
 * chapters, by its outline or its headings ([PdfParagraphs], [PdfLayout]), a page without text that
 * shows something as a picture, and its first page as the cover. A PDF without any text, as a scan
 * is, has nothing to convert.
 */
internal object PdfConverter {
    /**
     * Writes [source] as an EPUB to [to], telling [progress] how far it got, from 0 to 1. One
     * locked with a password is opened with [password], which isn't kept.
     */
    fun write(source: File, to: File, password: String?, progress: (Float) -> Unit) {
        // PDFium is only asked about what really is a PDF.
        if (Container.of(source) != Container.Pdf) throw IOException("Not a PDF")
        PdfPages.open(source, password).use { pdf ->
            val count = pdf.pageCount
            val pages =
                (0 until count).map { page ->
                    pdf.read(page).also { progress(READING * (page + 1) / count) }
                }
            val parts =
                PdfParagraphs(pages.map { it.lines }, figures = pages.map { it.figures }) { page ->
                        pdf.shows(page).also { progress(READING + LOOKING * (page + 1) / count) }
                    }
                    .parts
            if (parts.none { it is PdfPart.Text }) throw ConvertException(ConvertFailure.NoText)
            val title = pdfTitleOf(pdf.title) ?: BookDetails.titleFromName(source.name)
            val layout = PdfLayout(parts, count, pdfOutlineOf(source, count, password), title)
            val cover = pdf.cover(COVER_WIDTH)?.let { Resource(COVER, JPEG, it) }
            val pictures =
                layout.pictures.map { (name, part) ->
                    Resource(name, JPEG) {
                        if (part is PdfPart.Figure) pdf.figure(part.page, part.box)
                        else pdf.picture(part.page, PICTURE_WIDTH)
                    }
                }
            val book =
                WebBook(
                    details = detailsOf(title, pdf.author, parts),
                    chapters = layout.chapters,
                    resources = listOfNotNull(cover) + pictures,
                    contents = layout.contents,
                    cover = cover,
                    // A first page shown as a picture shows the cover already.
                    coverPage = parts.first() != PdfPart.Picture(0),
                )
            EpubPacker.pack(book, to) { progress(PACKING + (1 - PACKING) * it) }
        }
    }

    /**
     * What the PDF says about itself, and an id made from its text, the same each time. Its authors
     * are those the library lists it under, so the book it becomes is under the same ones.
     */
    internal fun detailsOf(title: String, author: String?, parts: List<PdfPart>): WebDetails {
        val digest = MessageDigest.getInstance("SHA-256")
        parts.filterIsInstance<PdfPart.Text>().forEach { digest.update(it.text.toByteArray()) }
        return WebDetails(
            title = title,
            identifier = "urn:uuid:${UUID.nameUUIDFromBytes(digest.digest())}",
            language = "und",
            authors = authorsIn(author.orEmpty(), PDF_AUTHORS).map { it.name },
        )
    }

    /**
     * How much of the work reading the PDF's text is, and looking at its pages without text;
     * drawing pictures and packing, the rest.
     */
    private const val READING = 0.4f
    private const val LOOKING = 0.1f
    private const val PACKING = READING + LOOKING
    private const val COVER = "images/cover.jpg"
    private const val JPEG = "image/jpeg"
    private const val COVER_WIDTH = 900
    private const val PICTURE_WIDTH = 1200
}

/** A page's lines of text, and where its figures are. */
private class PageRead(val lines: List<PdfLine>, val figures: List<PdfBox>)

/**
 * A PDF opened with PDFium for its pages' lines of text, and pictures of them. PDFium takes one
 * call at a time across kendai, so another PDF being read waits its turn.
 */
private class PdfPages(private val document: PdfDocument) : Closeable {
    val pageCount: Int = document.getPageCount()
    private val meta = document.getDocumentMeta()
    val title: String? = meta.title
    val author: String? = meta.author

    /**
     * [page]'s lines of text, measured from its top left corner, and its figures, their labels no
     * longer among the lines; a page written top to bottom has none. PdfiumAndroidKt doesn't take
     * PDFium's turn for everything that reads text, so the page takes it for all its reading, and
     * gives it back before what it read is laid out, so the reader isn't kept waiting meanwhile.
     */
    fun read(page: Int): PageRead {
        val drawn =
            PdfiumCoreU.lock.withLockBlocking {
                document.openPage(page)?.use { opened ->
                    val width = opened.getPageWidthPoint().toFloat()
                    val height = opened.getPageHeightPoint().toFloat()
                    val lines = opened.openTextPage().use { text -> drawnLinesOf(text, height) }
                    val inked = lines.isNotEmpty() && !readDown(lines)
                    PageDrawn(width, lines, if (inked) inkOf(opened, width) else null)
                }
            } ?: return PageRead(emptyList(), emptyList())
        val lines = laidOut(drawn.lines, drawn.width)
        val figures =
            if (lines.isEmpty() || drawn.ink == null) emptyList()
            else figuresOn(drawn.ink, lines, textSizeOf(lines))
        val labels = figures.flatMap { it.labels }.toSet()
        return PageRead(lines.filter { it !in labels }, figures.map { it.box })
    }

    /** A page's width, its lines as PDFium draws them, and its [ink], if it's to be looked at. */
    private class PageDrawn(val width: Float, val lines: List<DrawnLine>, val ink: PdfInk?)

    /**
     * [page], [width] points wide, drawn small, as which of its cells are inked: a cell is a few
     * points square, or more on a page so big it would be more than [MOST_CELLS] across.
     */
    private fun inkOf(page: PdfPage, width: Float): PdfInk {
        val across = ceil(width / INK_CELL).toInt().coerceIn(1, MOST_CELLS)
        val picture = drawPdfPage(page, across)
        try {
            val pixels = IntArray(picture.width * picture.height)
            picture.getPixels(pixels, 0, picture.width, 0, 0, picture.width, picture.height)
            val inked = BooleanArray(pixels.size) { inked(pixels[it]) }
            return PdfInk(picture.width, picture.height, width / picture.width, inked)
        } finally {
            picture.recycle()
        }
    }

    /** What's in [box] on [page], drawn to show its detail, as a JPEG. */
    fun figure(page: Int, box: PdfBox): ByteArray {
        val opened = document.openPage(page) ?: throw IOException("A page that can't be drawn")
        return opened.use {
            val scale = figureScale(box)
            val picture =
                createBitmap(
                    (box.width * scale).roundToInt().coerceAtLeast(1),
                    (box.height * scale).roundToInt().coerceAtLeast(1),
                )
            try {
                picture.eraseColor(Color.WHITE)
                it.renderPageBitmap(
                    picture,
                    startX = -(box.left * scale).roundToInt(),
                    startY = -(box.top * scale).roundToInt(),
                    drawSizeX = (it.getPageWidthPoint() * scale).roundToInt(),
                    drawSizeY = (it.getPageHeightPoint() * scale).roundToInt(),
                    renderAnnot = true,
                )
                val jpeg = ByteArrayOutputStream()
                picture.compress(Bitmap.CompressFormat.JPEG, FIGURE_QUALITY, jpeg)
                jpeg.toByteArray()
            } finally {
                picture.recycle()
            }
        }
    }

    /** Whether [page] shows anything between its margins, drawn small: not if it's blank. */
    fun shows(page: Int): Boolean {
        val picture = document.openPage(page)?.use { drawPdfPage(it, PROBE_WIDTH) } ?: return false
        try {
            val width = picture.width
            val pixels = IntArray(width * picture.height)
            picture.getPixels(pixels, 0, width, 0, 0, width, picture.height)
            // Running heads, feet and page numbers in the margins don't count.
            val rows =
                (picture.height * MARGIN).toInt() until (picture.height * (1 - MARGIN)).toInt()
            val inked = rows.sumOf { row ->
                (0 until width).count { inked(pixels[row * width + it]) }
            }
            return inked > rows.count() * width * SHOWS
        } finally {
            picture.recycle()
        }
    }

    /** [page] drawn [width] wide, as a JPEG. */
    fun picture(page: Int, width: Int): ByteArray =
        document.openPage(page)?.use { pdfPageJpeg(it, width) }
            ?: throw IOException("A page that can't be drawn")

    /**
     * The first page drawn [width] wide, as a JPEG, for the cover; null if PDFium can't open the
     * page, as the book is still worth reading.
     */
    fun cover(width: Int): ByteArray? = document.openPage(0)?.use { pdfPageJpeg(it, width) }

    private fun inked(pixel: Int): Boolean =
        minOf(Color.red(pixel), Color.green(pixel), Color.blue(pixel)) < INK

    override fun close() = document.close()

    companion object {
        /**
         * Opens [file], with [password] if it's locked with one; a PDF locked with another says so,
         * and one without pages is damaged.
         */
        fun open(file: File, password: String?): PdfPages {
            val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            var document: PdfDocument? = null
            var pages: PdfPages? = null
            try {
                document = PdfiumCore().newDocument(descriptor, password)
                if (document.getPageCount() == 0) throw ConvertException(ConvertFailure.Damaged)
                pages = PdfPages(document)
                return pages
            } catch (e: PdfPasswordException) {
                throw ConvertException(ConvertFailure.Password, e)
            } finally {
                // Whatever stopped it opening, it's closed again; a document closes its descriptor.
                if (pages == null) document?.close() ?: descriptor.close()
            }
        }

        private const val PROBE_WIDTH = 48

        /** How many points square a cell of a page drawn to find its figures is. */
        private const val INK_CELL = 3f

        /**
         * How many cells across a page is drawn in, at most, to find its figures: three times as
         * many as an A4 page's.
         */
        private const val MOST_CELLS = 600

        private const val FIGURE_QUALITY = 85
        private const val MARGIN = 0.1f

        /** How much of a page has to be inked to show anything. */
        private const val SHOWS = 0.01f
        private const val INK = 224
    }
}

/**
 * How many pixels to a point the figure in [box] is drawn at: two and a half, or fewer for a figure
 * that would be more than 1,600 pixels wide, or more than three times that tall, as a page is drawn
 * no taller, so a chart filling a page as long as a scroll is drawn as a picture a phone holds.
 */
internal fun figureScale(box: PdfBox): Float =
    minOf(
        FIGURE_SCALE,
        FIGURE_WIDTH / box.width.coerceAtLeast(1f),
        FIGURE_WIDTH * FIGURE_MOST_TALL / box.height.coerceAtLeast(1f),
    )

private const val FIGURE_SCALE = 2.5f
private const val FIGURE_WIDTH = 1600f
private const val FIGURE_MOST_TALL = 3
