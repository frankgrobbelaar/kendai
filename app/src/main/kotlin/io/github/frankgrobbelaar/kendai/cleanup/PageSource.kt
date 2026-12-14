package io.github.frankgrobbelaar.kendai.cleanup

import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import io.github.frankgrobbelaar.kendai.books.Comic
import io.github.frankgrobbelaar.kendai.books.ComicArchive
import io.github.frankgrobbelaar.kendai.books.ComicArchives
import io.github.frankgrobbelaar.kendai.books.OutlineEntry
import io.github.frankgrobbelaar.kendai.books.Pictures
import io.github.frankgrobbelaar.kendai.books.pdfOutlineOf
import io.github.frankgrobbelaar.kendai.convert.ConvertException
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.legere.pdfiumandroid.PdfDocument
import io.legere.pdfiumandroid.PdfiumCore
import io.legere.pdfiumandroid.api.PdfPasswordException
import io.legere.pdfiumandroid.core.unlocked.PdfiumCoreU
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A page drawn for Clean up: its [picture], and the [dpi] it was drawn at, for the fixes' sizes.
 */
internal class DrawnPage(val picture: Picture, val dpi: Float)

/**
 * A book's pages for Clean up: a PDF's, drawn through PDFium, or a comic's pictures. Each is drawn
 * as big as it's saved, or no longer than a side asked for, for the preview and the pages.
 */
internal interface PageSource {
    val count: Int

    /** Whether the book says it's read right to left, as manga do. */
    val rightToLeft: Boolean

    /** Page [index], its longest side at most [longest] pixels, or as big as it's saved if null. */
    suspend fun draw(index: Int, longest: Int? = null): DrawnPage

    /** Page [index] as a bitmap no longer than [longest] pixels, for a thumbnail. */
    suspend fun thumbnail(index: Int, longest: Int): Bitmap

    suspend fun close()

    companion object {
        /**
         * Opens [file], a PDF or a comic in [format], keeping what a comic's archive needs in
         * [cache]. Throws a [ConvertException] saying why it can't be opened.
         */
        suspend fun open(file: File, format: BookFormat, cache: File): PageSource =
            withContext(Dispatchers.IO) {
                if (!file.isFile) throw ConvertException(ConvertFailure.Missing)
                try {
                    if (format == BookFormat.Pdf) PdfPageSource.open(file)
                    else ComicPageSource(ComicArchives.open(file, cache) { true })
                } catch (e: ConvertException) {
                    throw e
                } catch (e: IOException) {
                    throw ConvertException(ConvertFailure.Damaged, e)
                }
            }
    }
}

/** A PDF's pages, and what it says about itself. */
internal interface PdfPages : PageSource {
    val title: String?
    val author: String?

    /** The PDF's outline, as the reader shows it. */
    fun outline(): List<OutlineEntry>

    /** Whether any of its first pages has text, rather than only a picture of a page. */
    suspend fun hasText(): Boolean
}

/** A PDF's pages, drawn through PDFium on white, as paper is. */
internal class PdfPageSource
private constructor(
    private val file: File,
    private val document: PdfDocument,
) : PdfPages {
    override val count: Int = document.getPageCount()
    override val rightToLeft = false
    private val meta = document.getDocumentMeta()
    override val title: String? = meta.title
    override val author: String? = meta.author

    /** Each page's resolution as scanned, read with PDFBox on first need; null where not known. */
    private val scanned: List<Float?> by lazy { scannedResolutions(file, count) }

    override fun outline(): List<OutlineEntry> = pdfOutlineOf(file, count)

    override suspend fun hasText(): Boolean =
        withContext(Dispatchers.IO) {
            // PdfiumAndroidKt doesn't take PDFium's turn for reading text, so this takes it.
            PdfiumCoreU.lock.withLockBlocking {
                (0 until minOf(count, TEXT_PAGES)).any { index ->
                    document.openPage(index)?.use { page ->
                        page.openTextPage().use { it.textPageCountChars() > 0 }
                    } == true
                }
            }
        }

    override suspend fun draw(index: Int, longest: Int?): DrawnPage =
        withContext(Dispatchers.IO) {
            val page = document.openPage(index) ?: throw ConvertException(ConvertFailure.Damaged)
            page.use {
                val shape = shapeOf(it.getPageWidthPoint(), it.getPageHeightPoint())
                val dpi =
                    if (longest != null) longest * POINTS / maxOf(shape.first, shape.second)
                    else fittedDpi(scanned[index] ?: SAVED_DPI, shape)
                val width = (shape.first * dpi / POINTS).roundToInt().coerceAtLeast(1)
                val height = (shape.second * dpi / POINTS).roundToInt().coerceAtLeast(1)
                val bitmap = createBitmap(width, height)
                try {
                    bitmap.eraseColor(Color.WHITE)
                    it.renderPageBitmap(bitmap, 0, 0, width, height, renderAnnot = true)
                    DrawnPage(bitmap.toPicture(), dpi)
                } finally {
                    bitmap.recycle()
                }
            }
        }

    override suspend fun thumbnail(index: Int, longest: Int): Bitmap =
        withContext(Dispatchers.IO) { draw(index, longest).picture.toBitmap() }

    override suspend fun close() = withContext(Dispatchers.IO) { document.close() }

    companion object {
        /** Opens [file]; a PDF locked with a password says so, and one without pages is damaged. */
        fun open(file: File): PdfPageSource {
            val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            var document: PdfDocument? = null
            var source: PdfPageSource? = null
            try {
                document = PdfiumCore().newDocument(descriptor)
                if (document.getPageCount() == 0) throw ConvertException(ConvertFailure.Damaged)
                source = PdfPageSource(file, document)
                return source
            } catch (e: PdfPasswordException) {
                throw ConvertException(ConvertFailure.Password, e)
            } finally {
                // Whatever stopped it opening, it's closed again; a document closes its descriptor.
                if (source == null) document?.close() ?: descriptor.close()
            }
        }

        /** A page's width and height in points, or A4's for a page that doesn't say. */
        private fun shapeOf(width: Int, height: Int): Pair<Float, Float> =
            if (width > 0 && height > 0) width.toFloat() to height.toFloat()
            else A4_WIDTH to A4_HEIGHT

        /** [dpi], or less for a page so big it would be more pixels than a page is drawn with. */
        private fun fittedDpi(dpi: Float, shape: Pair<Float, Float>): Float {
            val width = shape.first * dpi / POINTS
            val height = shape.second * dpi / POINTS
            val scale =
                minOf(1f, MOST_SIDE / maxOf(width, height), sqrt(MOST_PIXELS / (width * height)))
            return dpi * scale
        }

        /**
         * The resolution each of [file]'s [count] pages was scanned at, as the picture filling it
         * says, kept to what's worth saving; null for a page that isn't one picture.
         */
        private fun scannedResolutions(file: File, count: Int): List<Float?> =
            try {
                PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { document ->
                    document.pages.map(::scannedResolutionOf)
                }
            } catch (_: IOException) {
                // PDFBox can't read what PDFium can: the pages are drawn at the usual resolution.
                List(count) { null }
            } catch (_: RuntimeException) {
                // Likewise: PDFBox throws these too at what it can't make sense of.
                List(count) { null }
            }

        private fun scannedResolutionOf(page: PDPage): Float? {
            val box = page.cropBox
            val long = maxOf(box.width, box.height)
            val short = minOf(box.width, box.height)
            if (long <= 0f || short <= 0f) return null
            val scan =
                picturesOn(page)
                    .filter { (width, height) ->
                        val shape = maxOf(width, height).toFloat() / minOf(width, height)
                        abs(shape - long / short) < long / short * SAME_SHAPE
                    }
                    .maxByOrNull { (width, height) -> width.toLong() * height } ?: return null
            return (maxOf(scan.first, scan.second) * POINTS / long).coerceIn(LEAST_DPI, MOST_DPI)
        }

        /**
         * The width and height in pixels of each picture [page] draws itself, as their dictionaries
         * say: reading them, rather than the pictures, decodes nothing.
         */
        private fun picturesOn(page: PDPage): List<Pair<Int, Int>> {
            val objects =
                page.resources?.cosObject?.getCOSDictionary(COSName.XOBJECT) ?: return emptyList()
            return objects.keySet().mapNotNull { name ->
                val picture = objects.getDictionaryObject(name) as? COSStream
                val width = picture?.getInt(COSName.WIDTH) ?: 0
                val height = picture?.getInt(COSName.HEIGHT) ?: 0
                val image = picture?.getCOSName(COSName.SUBTYPE) == COSName.IMAGE
                if (image && width > 0 && height > 0) width to height else null
            }
        }

        private const val POINTS = 72f

        /** How many pages are looked through for text. */
        private const val TEXT_PAGES = 8

        /** The resolution a page is drawn at to be saved when the scan doesn't say. */
        private const val SAVED_DPI = 300f
        private const val LEAST_DPI = 150f
        private const val MOST_DPI = 400f

        /** How far a picture's shape can be from its page's for it to be the scan of the page. */
        private const val SAME_SHAPE = 0.05f
        private const val A4_WIDTH = 595f
        private const val A4_HEIGHT = 842f

        /** The longest side of a page drawn to be saved, and the most pixels it has. */
        private const val MOST_SIDE = 5000f
        private const val MOST_PIXELS = 9_000_000f
    }
}

/** A comic's pictures, and its ComicInfo.xml, which says how it's read. */
internal class ComicPageSource(private val archive: ComicArchive) : PageSource {
    override val count: Int = archive.pictures.size
    override val rightToLeft: Boolean = Comic(archive).rightToLeft == true
    val comicInfo: String? = archive.comicInfo

    /** Picture [index]'s own bytes, to keep as they are when nothing changes them. */
    suspend fun bytes(index: Int): ByteArray =
        archive.bytes(index) ?: throw ConvertException(ConvertFailure.Damaged)

    /** Picture [index]'s extension, lowercase, as its name has it. */
    fun extension(index: Int): String = archive.pictures[index].substringAfterLast('.').lowercase()

    override suspend fun draw(index: Int, longest: Int?): DrawnPage =
        withContext(Dispatchers.IO) {
            val side = longest ?: Int.MAX_VALUE / 2
            val bitmap =
                Pictures.whole(bytes(index), side, side)
                    ?: throw ConvertException(ConvertFailure.Damaged)
            try {
                // A comic doesn't say how big its pages are on paper; most are about 10 inches.
                DrawnPage(bitmap.toPicture(), maxOf(bitmap.width, bitmap.height) / COMIC_INCHES)
            } finally {
                bitmap.recycle()
            }
        }

    override suspend fun thumbnail(index: Int, longest: Int): Bitmap =
        withContext(Dispatchers.IO) {
            Pictures.whole(bytes(index), longest, longest)
                ?: throw ConvertException(ConvertFailure.Damaged)
        }

    override suspend fun close() = archive.close()

    private companion object {
        const val COMIC_INCHES = 10f
    }
}

/** The picture this bitmap holds, read a row at a time. */
internal fun Bitmap.toPicture(): Picture =
    Picture.of(width, height) { y, row -> getPixels(row, 0, width, 0, y, width, 1) }

/** A bitmap of this picture, written a row at a time. */
internal fun Picture.toBitmap(): Bitmap {
    val bitmap = createBitmap(width, height)
    val row = IntArray(width)
    for (y in 0 until height) {
        argbRow(y, row)
        bitmap.setPixels(row, 0, width, 0, y, width, 1)
    }
    return bitmap
}
