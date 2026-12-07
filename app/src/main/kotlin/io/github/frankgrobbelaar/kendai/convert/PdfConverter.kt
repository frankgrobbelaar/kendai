package io.github.frankgrobbelaar.kendai.convert

import android.graphics.Color
import android.os.ParcelFileDescriptor
import io.github.frankgrobbelaar.kendai.books.Container
import io.github.frankgrobbelaar.kendai.books.pdfOutlineOf
import io.github.frankgrobbelaar.kendai.books.pdfTitleOf
import io.github.frankgrobbelaar.kendai.library.BookDetails
import io.github.frankgrobbelaar.kendai.library.drawPdfPage
import io.github.frankgrobbelaar.kendai.library.pdfPageJpeg
import io.legere.pdfiumandroid.PdfDocument
import io.legere.pdfiumandroid.PdfTextPage
import io.legere.pdfiumandroid.PdfiumCore
import io.legere.pdfiumandroid.api.PdfPasswordException
import io.legere.pdfiumandroid.core.unlocked.PdfiumCoreU
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Converts a PDF into an EPUB, roughly, as its text without its layout: paragraphs and headings in
 * chapters, by its outline or its headings ([PdfParagraphs], [PdfLayout]), a page without text that
 * shows something as a picture, and its first page as the cover. A PDF without any text, as a scan
 * is, has nothing to convert.
 */
internal object PdfConverter {
    /** Writes [source] as an EPUB to [to], telling [progress] how far it got, from 0 to 1. */
    fun write(source: File, to: File, progress: (Float) -> Unit) {
        // PDFium is only asked about what really is a PDF.
        if (Container.of(source) != Container.Pdf) throw IOException("Not a PDF")
        PdfPages.open(source).use { pdf ->
            val count = pdf.pageCount
            val lines =
                (0 until count).map { page ->
                    pdf.linesOf(page).also { progress(READING * (page + 1) / count) }
                }
            val parts =
                PdfParagraphs(lines) { page ->
                        pdf.shows(page).also { progress(READING + LOOKING * (page + 1) / count) }
                    }
                    .parts
            if (parts.none { it is PdfPart.Text }) throw ConvertException(ConvertFailure.NoText)
            val title = pdfTitleOf(pdf.title) ?: BookDetails.titleFromName(source.name)
            val layout = PdfLayout(parts, count, pdfOutlineOf(source, count), title)
            val cover = pdf.cover(COVER_WIDTH)?.let { Resource(COVER, JPEG, it) }
            val pictures =
                layout.pictures.map { page ->
                    Resource(PdfLayout.pictureName(page), JPEG) { pdf.picture(page, PICTURE_WIDTH) }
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

    /** What the PDF says about itself, and an id made from its text, the same each time. */
    private fun detailsOf(title: String, author: String?, parts: List<PdfPart>): WebDetails {
        val digest = MessageDigest.getInstance("SHA-256")
        parts.filterIsInstance<PdfPart.Text>().forEach { digest.update(it.text.toByteArray()) }
        return WebDetails(
            title = title,
            identifier = "urn:uuid:${UUID.nameUUIDFromBytes(digest.digest())}",
            language = "und",
            authors = author.orEmpty().split(';').map { it.trim() }.filter { it.isNotEmpty() },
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
     * [page]'s lines of text, measured from its top left corner. PdfiumAndroidKt doesn't take
     * PDFium's turn for everything that reads text, so the page takes it for all its reading.
     */
    fun linesOf(page: Int): List<PdfLine> =
        PdfiumCoreU.lock.withLockBlocking {
            document
                .openPage(page)
                ?.use { opened ->
                    val height = opened.getPageHeightPoint().toFloat()
                    opened.openTextPage().use { text -> linesOf(text, height) }
                }
                .orEmpty()
        }

    private fun linesOf(text: PdfTextPage, height: Float): List<PdfLine> {
        val count = text.textPageCountChars()
        if (count <= 0) return emptyList()
        val chars = PageText.of(text, count)
        return LINE.findAll(chars.text)
            .mapNotNull { lineOf(text, chars, it.range, height) }
            .toList()
    }

    /**
     * The line PDFium has in [range] of [chars]: where its first row starts and its last ends, as
     * its rectangles go in reading order, and how far down they reach. Letters running up or down
     * the page, as a chart's labels or a paper's margin note do, aren't the text.
     */
    private fun lineOf(
        text: PdfTextPage,
        chars: PageText,
        range: IntRange,
        height: Float,
    ): PdfLine? {
        val first = chars.indexAt(range.first)
        val last = chars.indexAt(range.last)
        val rects =
            text.textPageGetRectsForRanges(intArrayOf(first, last - first + 1)).orEmpty().map {
                it.rect
            }
        if (rects.isEmpty()) return null
        val top = height - rects.maxOf { max(it.top, it.bottom) }
        val bottom = height - rects.minOf { min(it.top, it.bottom) }
        val wide = rects.maxOf { max(it.left, it.right) } - rects.minOf { min(it.left, it.right) }
        val upright = bottom - top > wide * UPRIGHT && last - first >= SHORTEST_UPRIGHT
        if (upright) return null
        val said =
            listOf(first, (first + last) / 2, last)
                .map { text.getFontSize(it).toFloat() }
                .sorted()[1]
        // A PDF that sizes its letters by stretching them says they're a point high; how tall
        // they're drawn is the next best thing.
        val stretched = said < SMALLEST_SIZE
        val line =
            PdfLine(
                text = chars.text.substring(range),
                left = rects.first().let { min(it.left, it.right) },
                top = top,
                right = rects.last().let { max(it.left, it.right) },
                bottom = bottom,
                size = if (stretched) measuredSize(text, chars, range) ?: (bottom - top) else said,
                measured = stretched,
            )
        // A letter PDFium can't place, as a damaged PDF's can be, isn't anywhere on the page.
        return line.takeIf {
            listOf(top, bottom, line.left, line.right, line.size).all(Float::isFinite)
        }
    }

    /**
     * How big [range]'s letters are, by how tall one of them is drawn: an "h" or a capital is about
     * seven tenths of the size, and an "x" a little under half. Null if there's none of them.
     */
    private fun measuredSize(text: PdfTextPage, chars: PageText, range: IntRange): Float? =
        MEASURES.firstNotNullOfOrNull { (letters, share) ->
            range
                .firstOrNull { chars.text[it] in letters }
                ?.let { text.textPageGetCharBox(chars.indexAt(it)) }
                ?.let { abs(it.top - it.bottom) / share }
                ?.takeIf { it >= SMALLEST_SIZE }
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
        /** Opens [file]; a PDF locked with a password says so, and one without pages is damaged. */
        fun open(file: File): PdfPages {
            val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            var document: PdfDocument? = null
            var pages: PdfPages? = null
            try {
                document = PdfiumCore().newDocument(descriptor)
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

        /** A run of a page's text between PDFium's line breaks, without spaces at its ends. */
        private val LINE = Regex("""\S(?:[^\r\n]*\S)?""")

        /** The smallest letters a PDF has, in points; anything smaller says nothing. */
        private const val SMALLEST_SIZE = 2f

        /**
         * Letters that are drawn about as tall as each other, and how tall, as a share of their
         * size: those as tall as an "h", capitals, and those as tall as an "x".
         */
        private val MEASURES =
            listOf("bdhkl" to 0.72f, "ABCDEFGHIKLMNOPRSTUVWXYZ" to 0.68f, "acemnorsuvwxz" to 0.46f)

        /** How much taller than wide a line is when its letters run up or down the page. */
        private const val UPRIGHT = 1.5f
        private const val SHORTEST_UPRIGHT = 3
        private const val PROBE_WIDTH = 48
        private const val MARGIN = 0.1f

        /** How much of a page has to be inked to show anything. */
        private const val SHOWS = 0.01f
        private const val INK = 224
    }
}

/**
 * A page's text as PDFium reads it, and which of PDFium's characters each of its own is: PDFium
 * counts a letter outside Unicode's first plane as one character, and Kotlin as two.
 */
private class PageText(val text: String, private val indices: IntArray?) {
    /** Which of PDFium's characters is at [offset] in [text]. */
    fun indexAt(offset: Int): Int = indices?.get(offset) ?: offset

    companion object {
        /**
         * [text]'s [count] characters, read at once, or a letter at a time if what's read at once
         * doesn't add up to them.
         */
        fun of(text: PdfTextPage, count: Int): PageText {
            val whole = text.textPageGetText(0, count)
            return when {
                whole == null -> aLetterAtATime(text, count)
                whole.length == count -> PageText(whole, null)
                whole.codePointCount(0, whole.length) == count -> PageText(whole, indicesOf(whole))
                else -> aLetterAtATime(text, count)
            }
        }

        /**
         * [text] read a letter at a time, each as PDFium spells it: a letter it can't spell shows
         * as nothing, and one outside Unicode's first plane, which Kotlin spells with two of its
         * characters, as one that's missing. PdfiumAndroidKt cuts that letter's number down to
         * Kotlin's size, so it isn't read as a number.
         */
        private fun aLetterAtATime(text: PdfTextPage, count: Int): PageText =
            PageText(
                String(
                    CharArray(count) {
                        val letter = text.textPageGetText(it, 1).orEmpty()
                        if (letter.isEmpty()) NOTHING else letter.singleOrNull() ?: MISSING
                    }
                ),
                null,
            )

        private fun indicesOf(text: String): IntArray {
            val indices = IntArray(text.length)
            var index = 0
            for (offset in text.indices) {
                indices[offset] = index
                // The first half of a pair is the same character as the second.
                if (!text[offset].isHighSurrogate()) index++
            }
            return indices
        }

        private const val MISSING = '�'

        /** A character that stands for nothing, which tidying the lines leaves out. */
        private const val NOTHING = '\u0000'
    }
}
