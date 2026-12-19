package io.github.frankgrobbelaar.kendai.books

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import androidx.core.graphics.scale
import io.github.frankgrobbelaar.kendai.library.NaturalOrder
import io.github.frankgrobbelaar.kendai.library.bookXmlParser
import io.github.frankgrobbelaar.kendai.library.xmlTextOrWindows
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.StringReader
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

/** The pictures inside a comic's archive, and what its ComicInfo.xml says. */
internal interface ComicArchive {
    /** The pictures' names, in the order they're read. */
    val pictures: List<String>

    /**
     * The comic's ComicInfo.xml as it's written, if it has one, to be read in the encoding it says,
     * as [comicInfoOf] reads it.
     */
    val comicInfo: ByteArray?

    /**
     * Each picture's shape, its width to its height, from its header, read as the archive opens;
     * null for one whose header can't be read, as a damaged picture's can't.
     */
    val shapes: List<Float?>

    /** Picture [index]'s bytes; null once the archive is closed. */
    suspend fun bytes(index: Int): ByteArray?

    /**
     * Each of the archive's other files ([isComicExtra]), in its order, as its path and a way to
     * [copy] its bytes, for converting the comic, which keeps them as they are. It reads the
     * archive through again, so only converting asks for them.
     */
    suspend fun eachExtra(each: (path: String, copy: (OutputStream) -> Unit) -> Unit)

    /** Closes the archive, as [PagedBook.close] closes a book. */
    suspend fun close()
}

/** A comic: its pages are the pictures in its archive, read as they're shown. */
internal class Comic(private val archive: ComicArchive) : PagedBook {
    private val info = archive.comicInfo?.let(::comicInfoOf).orEmpty()

    override val title: String? = comicTitleOf(info)

    override val pageCount: Int
        get() = archive.pictures.size

    // A picture whose shape can't be read is taken to be a page's usual shape.
    override val aspects: List<Float> = archive.shapes.map { it ?: PAGE_SHAPE }

    override val outline: List<OutlineEntry> = emptyList()

    // ComicInfo's Manga says "YesAndRightToLeft" for a comic read right to left.
    override val rightToLeft: Boolean? =
        info["Manga"]?.let { it.equals(RIGHT_TO_LEFT, ignoreCase = true) }

    override suspend fun page(index: Int, maxWidth: Int, maxHeight: Int): Bitmap? {
        val bytes = archive.bytes(index) ?: return null
        return withContext(Dispatchers.Default) { Pictures.whole(bytes, maxWidth, maxHeight) }
    }

    override suspend fun part(index: Int, width: Int, height: Int, part: Rect): Bitmap? {
        val bytes = archive.bytes(index) ?: return null
        return withContext(Dispatchers.Default) { Pictures.part(bytes, width, height, part) }
    }

    override suspend fun close() = archive.close()

    private companion object {
        const val RIGHT_TO_LEFT = "YesAndRightToLeft"

        /** A comic page's usual shape, its width to its height. */
        const val PAGE_SHAPE = 2f / 3
    }
}

/** Whether a file in a comic's archive is one of its pages: a picture, and not a Mac's leftover. */
internal fun isComicPage(path: String): Boolean {
    val name = path.substringAfterLast('/')
    return !path.startsWith(MAC_FOLDER) &&
        !name.startsWith(".") &&
        name.substringAfterLast('.', "").lowercase() in PICTURES
}

/**
 * Whether a file in a comic's archive is one besides its pages, such as its ComicInfo.xml, notes or
 * a picture kendai doesn't show, but not a Mac's leftovers: its __MACOSX folder, and the ._ file it
 * adds beside each file.
 */
internal fun isComicExtra(path: String): Boolean =
    !isComicPage(path) &&
        !path.startsWith(MAC_FOLDER) &&
        !path.substringAfterLast('/').startsWith(MAC_FORK)

/** A comic's pages from its archive's files, in the order their names number them. */
internal fun comicPagesOf(paths: List<String>): List<String> =
    paths.filter(::isComicPage).sortedWith(NaturalOrder)

/** Whether a file in a comic's archive is its ComicInfo.xml. */
internal fun isComicInfo(path: String): Boolean = path.equals(COMIC_INFO, ignoreCase = true)

/**
 * ComicInfo.xml's fields, by name: the text of each element in it, such as Title or Manga. A broken
 * one gives the fields before the break.
 */
internal fun comicInfoOf(xml: String): Map<String, String> = comicInfoOf {
    setInput(StringReader(xml))
}

/**
 * ComicInfo.xml's fields, as [comicInfoOf] its text gives them, from its [bytes], read as text as
 * [xmlTextOrWindows] reads it: in the encoding its byte order mark or declaration says, or else in
 * UTF-8, or else as Windows writes Western letters, as a tool that didn't say most likely wrote it.
 */
internal fun comicInfoOf(bytes: ByteArray): Map<String, String> =
    comicInfoOf(xmlTextOrWindows(bytes))

/** ComicInfo.xml's fields, read by a parser given its [input]. */
private fun comicInfoOf(input: XmlPullParser.() -> Unit): Map<String, String> {
    val fields = mutableMapOf<String, String>()
    var field: String? = null
    val text = StringBuilder()
    try {
        val parser = bookXmlParser().apply(input)
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            // Fields are the root's children; some, like Pages, hold elements of their own.
            if (parser.depth != FIELD_DEPTH) continue
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    field = parser.name
                    text.clear()
                }
                XmlPullParser.TEXT -> text.append(parser.text)
                XmlPullParser.END_TAG -> field?.let { fields[it] = text.toString().trim() }
            }
        }
    } catch (_: XmlPullParserException) {
        // A comic whose ComicInfo.xml is broken reads as one without the rest of it.
    } catch (_: IOException) {
        // Likewise.
    }
    return fields
}

private const val FIELD_DEPTH = 2

/**
 * The page ComicInfo.xml's list of pages, in [xml], marks as the comic's front cover, counting from
 * 0 in page order, if it marks one.
 */
internal fun comicFrontCoverOf(xml: String): Int? = comicFrontCoverOf {
    setInput(StringReader(xml))
}

/**
 * The page ComicInfo.xml marks as the comic's front cover, as [comicFrontCoverOf] its text gives
 * it, from its [bytes], read as text as [comicInfoOf] reads them.
 */
internal fun comicFrontCoverOf(bytes: ByteArray): Int? = comicFrontCoverOf(xmlTextOrWindows(bytes))

/** The page ComicInfo.xml marks as the comic's front cover, read by a parser given its [input]. */
private fun comicFrontCoverOf(input: XmlPullParser.() -> Unit): Int? {
    try {
        val parser = bookXmlParser().apply(input)
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType != XmlPullParser.START_TAG || parser.name != "Page") continue
            val types = parser.getAttributeValue(null, "Type").orEmpty().split(SPACES)
            if ("FrontCover" in types) {
                return parser.getAttributeValue(null, "Image")?.trim()?.toIntOrNull()
            }
        }
    } catch (_: XmlPullParserException) {
        // A comic whose ComicInfo.xml is broken has its first page as its cover.
    } catch (_: IOException) {
        // Likewise.
    }
    return null
}

/** A comic's title from its ComicInfo.xml's [fields]: its Title, or else its series and number. */
internal fun comicTitleOf(fields: Map<String, String>): String? =
    fields["Title"]?.takeIf { it.isNotBlank() }
        ?: listOfNotNull(fields["Series"], fields["Number"])
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .ifEmpty { null }

/** The most of one picture kendai reads into memory: a huge scan, but never a whole archive. */
internal const val MAX_PICTURE_BYTES = 64 * 1024 * 1024

private const val COMIC_INFO = "ComicInfo.xml"
private const val MAC_FOLDER = "__MACOSX/"
private const val MAC_FORK = "._"

/** What separates a page's types in ComicInfo.xml, as a list of them. */
private val SPACES = Regex("\\s+")
private val PICTURES = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "avif", "heic", "heif")

/** Decoding a comic's pictures to the size they're shown at. */
internal object Pictures {
    /**
     * The shape of the picture [picture] reads, its width to its height, from its header, which is
     * all that's read; null if it isn't a picture that can be decoded.
     */
    fun shapeOf(picture: InputStream): Float? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeStream(picture, null, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        return bounds.outWidth.toFloat() / bounds.outHeight
    }

    /** The picture in [bytes], as big as fits in the box, or null if it can't be decoded. */
    fun whole(bytes: ByteArray, maxWidth: Int, maxHeight: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val (fittedWidth, fittedHeight) =
            fitted(bounds.outWidth.toFloat() / bounds.outHeight, maxWidth, maxHeight)
        val (width, height) = drawnSize(fittedWidth, fittedHeight)
        val options =
            BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds.outWidth, width)
            }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.let {
            shrunk(it, width, height)
        }
    }

    /**
     * The [part] of the picture in [bytes], as if the whole picture were [width] by [height]; null
     * if the picture's format can't be decoded in parts.
     */
    fun part(bytes: ByteArray, width: Int, height: Int, part: Rect): Bitmap? {
        val decoder = regionDecoder(bytes) ?: return null
        return try {
            val across = decoder.width.toFloat() / width
            val down = decoder.height.toFloat() / height
            val region =
                Rect(
                    (part.left * across).roundToInt(),
                    (part.top * down).roundToInt(),
                    (part.right * across).roundToInt(),
                    (part.bottom * down).roundToInt(),
                )
            region
                .takeIf { it.intersect(0, 0, decoder.width, decoder.height) }
                ?.let {
                    val options =
                        BitmapFactory.Options().apply {
                            inSampleSize = sampleSize(it.width(), part.width())
                        }
                    decoder.decodeRegion(it, options)
                }
                ?.let { shrunk(it, part.width(), part.height()) }
        } finally {
            decoder.recycle()
        }
    }

    /** A decoder for parts of the picture in [bytes]; null if its format can't be decoded so. */
    private fun regionDecoder(bytes: ByteArray): BitmapRegionDecoder? =
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                BitmapRegionDecoder.newInstance(bytes, 0, bytes.size)
            } else {
                @Suppress("DEPRECATION")
                BitmapRegionDecoder.newInstance(bytes, 0, bytes.size, false)
            }
        } catch (_: IOException) {
            null
        }

    /** The largest power of two that still leaves [from] pixels at least [to] wide. */
    private fun sampleSize(from: Int, to: Int): Int {
        var sample = 1
        while (from / (sample * 2) >= to) sample *= 2
        return sample
    }

    /** [bitmap] scaled down to [width] by [height], if it's much bigger. */
    private fun shrunk(bitmap: Bitmap, width: Int, height: Int): Bitmap {
        if (bitmap.width <= width * BIG_ENOUGH) return bitmap
        val smaller = bitmap.scale(width, height)
        if (smaller !== bitmap) bitmap.recycle()
        return smaller
    }

    /** How much bigger than needed a picture may be before it's scaled down to save memory. */
    private const val BIG_ENOUGH = 1.25f
}
