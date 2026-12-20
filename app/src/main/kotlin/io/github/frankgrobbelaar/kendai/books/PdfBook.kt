package io.github.frankgrobbelaar.kendai.books

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.os.ParcelFileDescriptor
import io.github.frankgrobbelaar.kendai.convert.PdfLine
import io.github.frankgrobbelaar.kendai.convert.pdfLinesOf
import io.legere.pdfiumandroid.PdfPage
import io.legere.pdfiumandroid.api.Size
import io.legere.pdfiumandroid.core.unlocked.PdfDocumentU
import io.legere.pdfiumandroid.core.unlocked.PdfiumCoreU
import io.legere.pdfiumandroid.suspend.PdfDocumentKt
import io.legere.pdfiumandroid.suspend.PdfiumCoreKt
import java.io.Closeable
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * A PDF, read with PDFium. PDFium does one thing at a time across the app, and a document mustn't
 * close while one of its pages is being drawn or read, so drawing, reading and closing take turns,
 * away from the main thread: waiting for PDFium can take a while when the library is reading
 * another PDF.
 */
internal class PdfBook
private constructor(
    private val document: PdfDocumentKt,
    private val spots: PdfLinkSpots,
    override val title: String?,
    override val aspects: List<Float>,
    override val outline: List<OutlineEntry>,
) : PagedBook, PdfText {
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

    override suspend fun <T> readText(index: Int, read: (PdfPageText) -> T): T? = turns.withLock {
        if (closed) {
            null
        } else {
            withContext(Dispatchers.IO) {
                // PdfiumAndroidKt doesn't take PDFium's turn for everything that reads text, so
                // the page takes it for all its reading.
                PdfiumCoreU.lock.withLockBlocking {
                    val page =
                        document.getDocument().openPage(index)
                            ?: throw IOException("PDFium couldn't open page ${index + 1}")
                    page.use { OpenPageText(page, pageCount).use(read) }
                }
            }
        }
    }

    override suspend fun spotOf(from: Int, index: Int, to: Int): PageSpot? =
        withContext(Dispatchers.IO) { spots.spotOf(from, index, to) }

    override fun readyLinks() = spots.openAhead()

    override fun releaseLinks() = spots.letGo()

    override suspend fun close() {
        withContext(NonCancellable + Dispatchers.IO) {
            spots.close()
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
         * Opens [file], with its [password] if it's locked with one. Throws PDFium's password
         * exception for a PDF locked with a password that isn't [password], and an IOException for
         * one that's damaged. The password is kept, in memory only, until PDFBox has opened it to
         * read where its links go ([PdfLinkSpots]), and isn't saved; what PDFBox reads goes in
         * [scratch].
         */
        suspend fun open(file: File, password: String?, scratch: File): PdfBook {
            val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            var document: PdfDocumentKt? = null
            var book: PdfBook? = null
            try {
                val opened = PdfiumCoreKt(Dispatchers.IO).newDocument(descriptor, password)
                document = opened
                val sizes = opened.getPageSizes(POINTS)
                val outline =
                    withContext(Dispatchers.IO) { pdfOutlineOf(file, sizes.size, password) }
                book =
                    PdfBook(
                        document = opened,
                        spots = PdfLinkSpots(file, password, scratch),
                        title = pdfTitleOf(opened.getDocumentMeta().title),
                        aspects = sizes.map(::aspectOf),
                        outline = outline,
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

        /** An A4 page's shape, for a page that doesn't say what size it is. */
        private const val A4 = 210f / 297f

        /** How many times taller than wide, or wider than tall, a page is laid out at most. */
        private const val MOST_SLENDER = 20f
    }
}

/**
 * A page that PDFium has open, of a PDF of [pages], which can say where its letters are drawn. Each
 * is read as it's asked for: the text, which search reads, and which says where a sentence read
 * aloud is; the lines, which read-aloud makes its paragraphs of; where each letter is drawn, for
 * words to be selected; and the links. PDFium only reads the page's text once something asks for
 * it, so reading the links alone is quick.
 */
private class OpenPageText(private val page: PdfPage, private val pages: Int) :
    PdfPageText, Closeable {
    private val openedText = lazy { page.openTextPage() }
    private val textPage by openedText

    /** How many characters PDFium reads on the page. */
    private val count by lazy { textPage.textPageCountChars() }

    private val letters by lazy { count.takeIf { it > 0 }?.let { PdfiumText.of(textPage, it) } }

    override val text: String
        get() = letters?.text.orEmpty()

    override val lines: List<PdfLine> by lazy {
        pdfLinesOf(
            textPage,
            page.getPageWidthPoint().toFloat(),
            page.getPageHeightPoint().toFloat(),
        )
    }

    override val drawnText: DrawnText? by lazy {
        val letters = letters ?: return@lazy null
        // Each of PDFium's characters a range of its own, all read at once.
        val ranges = IntArray(count * 2) { if (it % 2 == 0) it / 2 else 1 }
        val drawn = arrayOfNulls<PageBox>(count)
        for (range in textPage.textPageGetRectsForRanges(ranges).orEmpty()) {
            val box = boxOf(range.rect)
            val index = range.rangeStart
            if (box != null && index in drawn.indices)
                drawn[index] = drawn[index]?.union(box) ?: box
        }
        DrawnText(letters, List(letters.text.length) { drawn[letters.indexAt(it)] })
    }

    override val links: List<PageLink> by lazy {
        // Counted as PDFium lists them, even those that go nowhere, as PDFBox finds them.
        page.getPageLinks().mapIndexedNotNull { index, link ->
            pageLinkOf(boxOf(link.bounds), link.destPageIdx, link.uri, pages, index)
        }
    }

    override fun boxesOf(ranges: List<IntRange>): List<List<PageBox>> {
        val letters = letters ?: return ranges.map { emptyList() }
        // PDFium's characters for each range: where it starts, and how many.
        val wanted =
            ranges
                .flatMap { range ->
                    val first = letters.indexAt(range.first)
                    listOf(first, letters.indexAt(range.last) - first + 1)
                }
                .toIntArray()
        val drawn = textPage.textPageGetRectsForRanges(wanted).orEmpty().groupBy { it.rangeStart }
        return ranges.indices.map { range ->
            linesOf(drawn[wanted[range * 2]].orEmpty().mapNotNull { boxOf(it.rect) })
        }
    }

    override fun close() {
        if (openedText.isInitialized()) textPage.close()
    }

    /**
     * [rect], in the page's own measures, as a share of the page as it's drawn, turned as the page
     * says it's turned; null if PDFium can't place it, as a damaged PDF's letters can be.
     */
    private fun boxOf(rect: RectF): PageBox? {
        val drawn = page.mapRectToDevice(0, 0, BOX_SCALE, BOX_SCALE, 0, rect)
        if (drawn.left < 0 && drawn.right < 0) return null
        val scale = BOX_SCALE.toFloat()
        return PageBox(
            left = min(drawn.left, drawn.right) / scale,
            top = min(drawn.top, drawn.bottom) / scale,
            right = max(drawn.left, drawn.right) / scale,
            bottom = max(drawn.top, drawn.bottom) / scale,
        )
    }
}

/** How big a page is taken to be to place its letters on it: fine enough to be exact. */
private const val BOX_SCALE = 1_000_000

/**
 * [file]'s outline, deepest last, without lines that go nowhere in it. PdfiumAndroidKt's own walk
 * goes round for ever in an outline whose lines lead back to each other, as a damaged PDF's can, so
 * the PDF is opened again through PDFium's core, with its [password] if it's locked with one, and
 * walked here, each line once, taking PDFium's turn as PdfiumAndroidKt does. It waits for that
 * turn, so it's called away from the main thread.
 */
internal fun pdfOutlineOf(file: File, pages: Int, password: String? = null): List<OutlineEntry> =
    PdfiumCoreU.lock.withLockBlocking {
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val document =
            try {
                PdfiumCoreU().newDocument(descriptor, password)
            } catch (e: IOException) {
                descriptor.close()
                throw e
            }
        // Closing the document closes its descriptor.
        document.use { walkOutline(it, pages) }
    }

private fun walkOutline(document: PdfDocumentU, pages: Int): List<OutlineEntry> {
    val native = document.nativeFactory.getNativeDocument()
    val pointer = document.mNativeDocPtr
    val entries = mutableListOf<OutlineEntry>()
    val seen = HashSet<Long>()
    fun add(first: Long, depth: Int) {
        var mark = first
        while (mark != 0L && seen.add(mark) && entries.size < MOST_OUTLINE_LINES) {
            val title = native.getBookmarkTitle(mark).trim()
            val page = native.getBookmarkDestIndex(pointer, mark)
            if (title.isNotEmpty() && page in 0 until pages) {
                entries += OutlineEntry(title, depth, page.toInt())
            }
            if (depth + 1 < DEEPEST_OUTLINE) {
                add(native.getFirstChildBookmark(pointer, mark), depth + 1)
            }
            mark = native.getSiblingBookmark(pointer, mark)
        }
    }
    add(native.getFirstChildBookmark(pointer, 0L), depth = 0)
    return entries
}

/** The deepest an outline goes, as PdfiumAndroidKt has it, and the most lines it has. */
private const val DEEPEST_OUTLINE = 16
private const val MOST_OUTLINE_LINES = 10_000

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
