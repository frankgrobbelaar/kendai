package io.github.frankgrobbelaar.kendai.cleanup

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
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
import io.github.frankgrobbelaar.kendai.library.xmlTextOrWindows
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

    /**
     * Page [index], its longest side at most [longest] pixels, or as big as it's saved if null, and
     * then no bigger than Shrink keeps a page if [shrunk]; a PDF's with its [annotations], the
     * looks of its notes, stamps and form fields, unless that's false, as for reading the page's
     * own text.
     */
    suspend fun draw(
        index: Int,
        longest: Int? = null,
        shrunk: Boolean = false,
        annotations: Boolean = true,
    ): DrawnPage

    /** Page [index] as a bitmap no longer than [longest] pixels, for a thumbnail. */
    suspend fun thumbnail(index: Int, longest: Int): Bitmap

    suspend fun close()

    companion object {
        /**
         * Opens [file], a PDF or a comic in [format], keeping what a comic's archive or PDFBox
         * needs meanwhile in [cache], to draw pages as big as they're saved with no more than
         * [mostPixels] each. Throws a [ConvertException] saying why it can't be opened.
         */
        suspend fun open(
            file: File,
            format: BookFormat,
            cache: File,
            mostPixels: Int = MOST_PIXELS,
        ): PageSource =
            withContext(Dispatchers.IO) {
                if (!file.isFile) throw ConvertException(ConvertFailure.Missing)
                try {
                    if (format == BookFormat.Pdf) PdfPageSource.open(file, mostPixels, cache)
                    else ComicPageSource(ComicArchives.open(file, cache) { true }, mostPixels)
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

    /** Whether any of its pages has text, rather than only a picture of a page. */
    suspend fun hasText(): Boolean

    /** Whether a password protects it from changes, which a cleaned-up copy can't keep. */
    suspend fun protectedFromChanges(): Boolean

    /** The language it says its text is in, as a BCP 47 tag such as "ja-JP", if it says. */
    suspend fun language(): String?
}

/**
 * A PDF's pages, drawn through PDFium on white, as paper is, with no more than [mostPixels]; what
 * PDFBox reads of it has its scratch files in [scratch].
 */
internal class PdfPageSource
private constructor(
    private val file: File,
    private val document: PdfDocument,
    private val mostPixels: Int,
    private val scratch: File,
) : PdfPages {
    override val count: Int = document.getPageCount()
    override val rightToLeft = false
    private val meta = document.getDocumentMeta()
    override val title: String? = meta.title
    override val author: String? = meta.author

    /** Each page's resolution as scanned, read with PDFBox on first need; null where not known. */
    private val scanned: List<Float?> by lazy { scannedResolutions(file, count, scratch) }

    override fun outline(): List<OutlineEntry> = pdfOutlineOf(file, count)

    override suspend fun hasText(): Boolean =
        withContext(Dispatchers.IO) {
            // PdfiumAndroidKt doesn't take PDFium's turn for reading text, so this takes it. A
            // scan's pages are each one picture, quick to look through, and the first page with
            // text ends it.
            PdfiumCoreU.lock.withLockBlocking {
                (0 until count).any { index ->
                    document.openPage(index)?.use { page ->
                        page.openTextPage().use { it.textPageCountChars() > 0 }
                    } == true
                }
            }
        }

    override suspend fun draw(
        index: Int,
        longest: Int?,
        shrunk: Boolean,
        annotations: Boolean,
    ): DrawnPage =
        withContext(Dispatchers.IO) {
            val page = document.openPage(index) ?: throw ConvertException(ConvertFailure.Damaged)
            page.use {
                val shape = shapeOf(it.getPageWidthPoint(), it.getPageHeightPoint())
                val dpi =
                    if (longest != null) longest * POINTS / maxOf(shape.first, shape.second)
                    // PDFBox may count the pages differently, mending a damaged PDF its own way.
                    else savedDpi(scanned.getOrNull(index), shape, mostPixels, shrunk)
                val width = (shape.first * dpi / POINTS).roundToInt().coerceAtLeast(1)
                val height = (shape.second * dpi / POINTS).roundToInt().coerceAtLeast(1)
                val bitmap = createBitmap(width, height)
                try {
                    bitmap.eraseColor(Color.WHITE)
                    it.renderPageBitmap(bitmap, 0, 0, width, height, renderAnnot = annotations)
                    DrawnPage(bitmap.toPicture(), dpi)
                } finally {
                    bitmap.recycle()
                }
            }
        }

    override suspend fun thumbnail(index: Int, longest: Int): Bitmap =
        withContext(Dispatchers.IO) { draw(index, longest).picture.toBitmap() }

    override suspend fun protectedFromChanges(): Boolean =
        withContext(Dispatchers.IO) { protectedFromChanges(file, scratch) }

    override suspend fun language(): String? =
        withContext(Dispatchers.IO) { languageOf(file, scratch) }

    override suspend fun close() = withContext(Dispatchers.IO) { document.close() }

    companion object {
        /**
         * Opens [file], with PDFBox's scratch files in [scratch]; a PDF locked with a password says
         * so, and one without pages is damaged.
         */
        fun open(file: File, mostPixels: Int, scratch: File): PdfPageSource {
            val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            var document: PdfDocument? = null
            var source: PdfPageSource? = null
            try {
                document = PdfiumCore().newDocument(descriptor)
                if (document.getPageCount() == 0) throw ConvertException(ConvertFailure.Damaged)
                source = PdfPageSource(file, document, mostPixels, scratch)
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

        /**
         * The resolution a page [shape] points big is drawn at to be saved: as it was [scanned], or
         * the usual if that isn't known, kept to [most] pixels ([fittedDpi]), and to what Shrink
         * keeps if it's [shrunk].
         */
        internal fun savedDpi(
            scanned: Float?,
            shape: Pair<Float, Float>,
            most: Int,
            shrunk: Boolean,
        ): Float {
            val dpi = fittedDpi(scanned ?: SAVED_DPI, shape, most)
            return if (shrunk) minOf(dpi, SHRUNK_DPI) else dpi
        }

        /** [dpi], or less for a page so big it would be more than [most] pixels, or too long. */
        private fun fittedDpi(dpi: Float, shape: Pair<Float, Float>, most: Int): Float {
            val width = shape.first * dpi / POINTS
            val height = shape.second * dpi / POINTS
            val scale = minOf(1f, MOST_SIDE / maxOf(width, height), sqrt(most / (width * height)))
            return dpi * scale
        }

        /**
         * Whether [file], which opens without a password, is protected from changes by one, as
         * PDFBox reads it, with its scratch files in [scratch]; a PDF PDFBox can't read says no, as
         * Clean up can't keep anything of it.
         */
        internal fun protectedFromChanges(file: File, scratch: File): Boolean =
            try {
                PDDocument.load(file, scratchMemory(scratch)).use { it.isEncrypted }
            } catch (_: IOException) {
                false
            }

        /**
         * The resolution each of [file]'s [count] pages was scanned at, as the picture filling it
         * says, kept to what's worth saving; null for a page that isn't one picture. PDFBox's
         * scratch files go in [scratch].
         */
        private fun scannedResolutions(file: File, count: Int, scratch: File): List<Float?> =
            try {
                PDDocument.load(file, scratchMemory(scratch)).use { document ->
                    document.pages.map(::scannedResolutionOf)
                }
            } catch (_: IOException) {
                // PDFBox can't read what PDFium can: the pages are drawn at the usual resolution.
                List(count) { null }
            } catch (_: RuntimeException) {
                // Likewise: PDFBox throws these too at what it can't make sense of.
                List(count) { null }
            }

        /**
         * The language [file] says its text is in, its catalog's /Lang, read with PDFBox, its
         * scratch files in [scratch]; null if it doesn't say, or PDFBox can't read it.
         */
        private fun languageOf(file: File, scratch: File): String? =
            try {
                PDDocument.load(file, scratchMemory(scratch)).use {
                    it.documentCatalog.language?.trim()?.ifEmpty { null }
                }
            } catch (_: IOException) {
                null
            } catch (_: RuntimeException) {
                // PDFBox throws these too at what it can't make sense of.
                null
            }

        /** PDFBox's memory for a PDF: files in [scratch], where there's room for the job. */
        private fun scratchMemory(scratch: File) =
            MemoryUsageSetting.setupTempFileOnly().setTempDir(scratch)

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

        /** The resolution a page is drawn at to be saved when the scan doesn't say. */
        private const val SAVED_DPI = 300f
        private const val LEAST_DPI = 150f
        private const val MOST_DPI = 400f

        /** How far a picture's shape can be from its page's for it to be the scan of the page. */
        private const val SAME_SHAPE = 0.05f
        private const val A4_WIDTH = 595f
        private const val A4_HEIGHT = 842f

        /** The longest side of a page drawn to be saved. */
        private const val MOST_SIDE = 5000f
    }
}

/**
 * A comic's pictures, and its ComicInfo.xml, which says how it's read; each drawn to be saved with
 * no more than [mostPixels].
 */
internal class ComicPageSource(
    private val archive: ComicArchive,
    private val mostPixels: Int = MOST_PIXELS,
) : PageSource {
    override val count: Int = archive.pictures.size
    override val rightToLeft: Boolean = Comic(archive).rightToLeft == true
    /**
     * Its ComicInfo.xml's text, read in the encoding it says it's in, or as Windows writes it if it
     * isn't text in that ([xmlTextOrWindows]).
     */
    val comicInfo: String? = archive.comicInfo?.let(::xmlTextOrWindows)

    /** Picture [index]'s own bytes, to keep as they are when nothing changes them. */
    suspend fun bytes(index: Int): ByteArray =
        archive.bytes(index) ?: throw ConvertException(ConvertFailure.Damaged)

    /** Whether picture [index] is bigger than Shrink keeps a page: its shorter side is longer. */
    suspend fun oversized(index: Int): Boolean {
        val bytes = bytes(index)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        return minOf(bounds.outWidth, bounds.outHeight) > SHRUNK_SIDE
    }

    /** Picture [index]'s extension, lowercase, as its name has it. */
    fun extension(index: Int): String = archive.pictures[index].substringAfterLast('.').lowercase()

    override suspend fun draw(
        index: Int,
        longest: Int?,
        shrunk: Boolean,
        annotations: Boolean,
    ): DrawnPage =
        withContext(Dispatchers.IO) {
            val bytes = bytes(index)
            val bitmap =
                (if (longest != null) Pictures.whole(bytes, longest, longest)
                else decodedAtMost(bytes, mostPixels, if (shrunk) SHRUNK_SIDE else null))
                    ?: throw ConvertException(ConvertFailure.Damaged)
            try {
                // A comic doesn't say how big its pages are on paper; most are about 10 inches.
                // A comic's few coloured pixels, a logo's or a title's, stay coloured.
                DrawnPage(
                    bitmap.toPicture(faintColour = true),
                    maxOf(bitmap.width, bitmap.height) / COMIC_INCHES,
                )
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

/**
 * The picture in [bytes] with no more than [most] pixels, and its shorter side no longer than
 * [shorter], scaled down to that if it's bigger, rather than to about that, as a page's can be most
 * of the memory Android gives kendai; null if it can't be decoded.
 */
internal fun decodedAtMost(bytes: ByteArray, most: Int, shorter: Int?): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val width = bounds.outWidth
    val height = bounds.outHeight
    if (width <= 0 || height <= 0) return null
    val sideScale = if (shorter != null) shorter.toDouble() / minOf(width, height) else 1.0
    val scale = minOf(1.0, sqrt(most / (width.toDouble() * height)), sideScale)
    val wantedWidth = (width * scale).toInt().coerceAtLeast(1)
    val wantedHeight = (height * scale).toInt().coerceAtLeast(1)
    // Decoded at half or less where that still leaves enough, to save decoding it whole.
    var sample = 1
    while (width / (sample * 2) >= wantedWidth && height / (sample * 2) >= wantedHeight) {
        sample *= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.let {
        scaledDown(it, wantedWidth, wantedHeight)
    }
}

/** [bitmap] scaled down to [width] by [height] if it's bigger, which lets it go. */
internal fun scaledDown(bitmap: Bitmap, width: Int, height: Int): Bitmap {
    if (bitmap.width <= width && bitmap.height <= height) return bitmap
    val scaled = bitmap.scale(width, height)
    if (scaled !== bitmap) bitmap.recycle()
    return scaled
}

/**
 * The resolution Shrink keeps a PDF's pages drawn again to: what's long been scanned at, as text
 * read again or recognised needs no more, and about as many pixels as the largest screens kendai
 * reads on show across a page, 2,480 across A4.
 */
internal const val SHRUNK_DPI = 300f

/**
 * The shorter side Shrink keeps a comic's page to, in pixels: as many as the largest screens kendai
 * reads on show across a page, the 2,400 of 13.3-inch e-ink readers' 2,400 by 3,200, more than the
 * biggest tablets, about 1,850 by 2,960. A page of a comic is about 1 by 1.5, so it's 2,400 by
 * 3,600 at most, under [MOST_PIXELS]; a long strip keeps its length.
 */
internal const val SHRUNK_SIDE = 2400

/** The most pixels a page is drawn with to be cleaned up: an A4 page's at 300 dpi. */
internal const val MOST_PIXELS = 9_000_000

/**
 * The most pixels a page is drawn with to be cleaned up on a device that gives kendai [megabytes]
 * of memory, as ActivityManager's memoryClass says: a colour page takes about 8 bytes a pixel as
 * it's fixed, kept to a third of that memory, and to [MOST_PIXELS] however much there is. An e-ink
 * reader's is often small.
 */
fun mostPixelsFor(megabytes: Int): Int =
    minOf(MOST_PIXELS.toLong(), megabytes.toLong() * MEGABYTE / HEAP_SHARE / BYTES_PER_PIXEL)
        .toInt()

private const val MEGABYTE = 1024L * 1024
private const val HEAP_SHARE = 3
private const val BYTES_PER_PIXEL = 8

/**
 * The picture this bitmap holds, read a row at a time: grey if hardly any of it is coloured, as a
 * scan on yellowed paper is, or only if none of it is, to keep [faintColour].
 */
internal fun Bitmap.toPicture(faintColour: Boolean = false): Picture =
    Picture.of(width, height, faintColour) { y, row -> getPixels(row, 0, width, 0, y, width, 1) }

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
