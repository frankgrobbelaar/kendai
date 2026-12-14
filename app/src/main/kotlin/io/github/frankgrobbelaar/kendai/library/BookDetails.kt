package io.github.frankgrobbelaar.kendai.library

import android.util.Log
import io.github.frankgrobbelaar.kendai.convert.DocumentConverter
import io.github.frankgrobbelaar.kendai.files.FileSource
import io.github.frankgrobbelaar.kendai.files.Source
import java.io.File
import java.io.IOException
import org.xmlpull.v1.XmlPullParserException

/** What a book says about itself. */
data class Details(
    val title: String,
    val author: String = "",
    val series: String = "",
    val seriesIndex: Double? = null,
    /** The book's number in its series as the book writes it: 2, 2.5 or, in a comic, 1A. */
    val seriesNumber: String = "",
    /** The first lines of a plain-text guide, to draw its cover from. */
    val excerpt: String = "",
)

/** A book's place in its series, from its [number] as the book writes it, if that's a number. */
internal fun seriesIndexOf(number: String): Double? =
    number.toDoubleOrNull()?.takeIf { it.isFinite() }

/** A book's details, and its cover picture as the book holds it, if it has one. */
class Found(val details: Details, val cover: ByteArray? = null)

/**
 * Reads what a book's file says about itself: the title, author and series, and the cover. What
 * can't be read, from a damaged file or a format not read yet, falls back to the file's name, so
 * the book is still in the library.
 */
object BookDetails {
    // Books are whatever people have on their devices, damaged and odd ones included. One that a
    // reader trips over in a way nobody foresaw is still a book, named after its file; without
    // this, kendai would stop at it on every look, each time it opened.
    fun read(file: File, format: BookFormat): Found =
        try {
            FileSource(file).use { read(it, file.name, format) }
        } catch (_: IOException) {
            Found(Details(title = titleFromName(file.name)))
        }

    /**
     * The details of the book called [name] that [source] reads: a file on the device, or on a
     * server, read a part at a time.
     */
    @Suppress("TooGenericExceptionCaught")
    fun read(source: Source, name: String, format: BookFormat): Found {
        val fallback = Details(title = titleFromName(name))
        return try {
            readAs(format, source, name, fallback)
        } catch (_: IOException) {
            Found(fallback)
        } catch (_: XmlPullParserException) {
            Found(fallback)
        } catch (_: IllegalArgumentException) {
            // A cover that isn't valid Base64.
            Found(fallback)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Couldn't read the details of $name", e)
            Found(fallback)
        } catch (e: OutOfMemoryError) {
            // What reading them took is let go of as this returns, as a conversion's is.
            Log.w(TAG, "Not enough memory to read the details of $name", e)
            Found(fallback)
        }
    }

    private fun readAs(format: BookFormat, source: Source, name: String, fallback: Details): Found =
        when (format) {
            BookFormat.Epub -> Zip.of(source).use { Epub.read(it, fallback) }
            BookFormat.Fb2 -> Fb2.read(source, fallback)
            BookFormat.Pdf -> PdfDetails.read(source, fallback)
            BookFormat.Cbz,
            BookFormat.Cbr,
            BookFormat.Cb7,
            BookFormat.Cbt -> ComicDetails.read(source, fallback)
            BookFormat.Txt -> Found(fallback.copy(excerpt = PlainText.excerptOf(source)))
            // A document's title as its book has it, read from its start.
            BookFormat.Markdown ->
                Found(
                    fallback.copy(
                        title = DocumentConverter.markdownTitleOf(source) ?: fallback.title
                    )
                )
            BookFormat.Html ->
                Found(
                    fallback.copy(
                        title = DocumentConverter.htmlTitleOf(source, name) ?: fallback.title
                    )
                )
            BookFormat.Mobi,
            BookFormat.Azw,
            BookFormat.Azw3 -> KindleDetails.read(source, fallback)
        }

    /** A title from a file's name: without its extension, with underscores as spaces. */
    internal fun titleFromName(name: String): String =
        name.substringBeforeLast('.').replace('_', ' ').replace(SPACES, " ").trim().ifEmpty { name }

    private const val TAG = "BookDetails"
    private val SPACES = Regex("\\s+")
}
