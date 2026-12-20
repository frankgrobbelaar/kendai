package io.github.frankgrobbelaar.kendai.convert

import android.util.Log
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import java.io.File
import java.io.IOException
import java.nio.charset.Charset
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Why a book couldn't be converted. */
enum class ConvertFailure {
    /** The file isn't where it was. */
    Missing,

    /** The file is damaged, or isn't what its name says. */
    Damaged,

    /** There's no room left on the device for the new file. */
    NoSpace,

    /** The book is too big to convert in the memory Android gives kendai. */
    TooBig,

    /** The book is locked with DRM, which kendai doesn't open. */
    Locked,

    /** The PDF is locked with a password, which wasn't given when it was asked for. */
    Password,

    /** The PDF has no text to convert, only pictures of its pages, as a scan has. */
    NoText,

    /** Every page is blank, so leaving out blank pages would leave nothing. */
    Blank,

    /** Shrinking, all that was asked for, would make the book no smaller. */
    NotSmaller,

    /** A language its text was to be recognised in isn't downloaded any more. */
    NoLanguage,

    /**
     * Tesseract wouldn't start to recognise its text, short of memory or unable to read a model.
     */
    NoRecogniser,

    /**
     * It was made to take its book's place, but couldn't be saved there, in a way nobody foresaw.
     */
    NotSaved,

    /**
     * The book is on a server that couldn't be reached as it was fetched, or that wouldn't let
     * kendai have it.
     */
    NotFetched,

    /**
     * The book changed after its job was set up, so what was chosen for it, as Clean up's pages or
     * Convert to UTF-8's encoding, may not fit it any more.
     */
    Changed,
}

/** A conversion that failed, saying [why]. */
class ConvertException(val why: ConvertFailure, cause: Throwable? = null) :
    IOException(why.name, cause)

/**
 * Converts books from one format into another: into EPUB from formats Readium doesn't read, so they
 * open in the reader and can be saved as EPUBs, comics into CBZ, whose details can be fixed, and
 * EPUBs into MOBI and AZW3, to copy to a Kindle.
 */
interface Converter {
    /** What a book in [format] can become, in the order they're offered; none for nothing. */
    fun targetsOf(format: BookFormat): List<BookFormat>

    /**
     * Writes [source] as a book in [into] to [to], telling [progress] how far it got, from 0 to 1;
     * a PDF locked with a password is opened with [password]. Stops with a CancellationException
     * soon after it's cancelled, and throws a ConvertException saying why when it can't.
     */
    suspend fun convert(
        source: File,
        into: BookFormat,
        to: File,
        password: String? = null,
        progress: (Float) -> Unit = {},
    )

    /**
     * Writes [source], a plain-text guide written [from] an older encoding, in UTF-8 to [to], as
     * [convert] writes a book.
     */
    suspend fun recode(source: File, from: TextEncoding, to: File, progress: (Float) -> Unit = {})

    /**
     * Writes [guide], a plain-text guide, as a book in EPUB to [to], its words read as Markdown's
     * are, from [text], the guide itself or its copy in UTF-8, in [charset], the guide reader's, as
     * [convert] writes a book.
     */
    suspend fun readAsBook(
        guide: File,
        text: File,
        charset: Charset,
        to: File,
        progress: (Float) -> Unit = {},
    )
}

/**
 * Kendai's own converters, since Calibre's are GPL: FB2, Kindle books, PDFs, Markdown and HTML into
 * EPUB, EPUBs into MOBI and AZW3, comics in RAR, 7z and tar archives into CBZ, and guides into
 * UTF-8, or into EPUB to read as books.
 */
class BookConverter(private val io: CoroutineDispatcher = Dispatchers.IO) : Converter {
    override fun targetsOf(format: BookFormat): List<BookFormat> =
        when (format) {
            BookFormat.Fb2,
            BookFormat.Mobi,
            BookFormat.Azw,
            BookFormat.Azw3,
            BookFormat.Pdf,
            BookFormat.Markdown,
            BookFormat.Html -> listOf(BookFormat.Epub)
            BookFormat.Cbr,
            BookFormat.Cb7,
            BookFormat.Cbt -> listOf(BookFormat.Cbz)
            BookFormat.Epub -> listOf(BookFormat.Mobi, BookFormat.Azw3)
            else -> emptyList()
        }

    override suspend fun convert(
        source: File,
        into: BookFormat,
        to: File,
        password: String?,
        progress: (Float) -> Unit,
    ) {
        val format = BookFormat.of(source.name)
        require(format != null && into in targetsOf(format)) {
            "${source.name} can't become a ${into.label}"
        }
        writing(source, to, progress) { report ->
            val reading = { done: Float -> report(done * READING) }
            when (format) {
                BookFormat.Fb2 -> pack(Fb2Converter.read(source, reading), to, report)
                BookFormat.Markdown ->
                    pack(DocumentConverter.readMarkdown(source, report = reading), to, report)
                BookFormat.Html -> pack(DocumentConverter.readHtml(source, reading), to, report)
                BookFormat.Pdf -> PdfConverter.write(source, to, password, report)
                BookFormat.Epub ->
                    if (into == BookFormat.Azw3) EpubToAzw3.write(source, to, report)
                    else EpubToMobi.write(source, to, report)
                BookFormat.Cbr,
                BookFormat.Cb7,
                BookFormat.Cbt -> ComicConverter.write(source, to, report)
                else -> KindleConverter.write(source, to, report)
            }
        }
    }

    override suspend fun recode(
        source: File,
        from: TextEncoding,
        to: File,
        progress: (Float) -> Unit,
    ) = writing(source, to, progress) { report -> TextRecoder.write(source, from, to, report) }

    override suspend fun readAsBook(
        guide: File,
        text: File,
        charset: Charset,
        to: File,
        progress: (Float) -> Unit,
    ) =
        writing(text, to, progress) { report ->
            val reading = { done: Float -> report(done * READING) }
            pack(DocumentConverter.readMarkdown(guide, text, charset, reading), to, report)
        }

    /**
     * Writes [source] to [to] with [write], telling [progress] how far it got. Whatever goes wrong
     * takes [to] away again and, unless it was stopping, says why the book wasn't converted.
     */
    // Books are whatever people have on their devices. One that a converter trips over in a way
    // nobody foresaw is a damaged book, not a reason for kendai to stop.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun writing(
        source: File,
        to: File,
        progress: (Float) -> Unit,
        write: suspend (report: (Float) -> Unit) -> Unit,
    ) =
        withContext(io) {
            if (!source.isFile) throw ConvertException(ConvertFailure.Missing)
            // The converters read in plain loops, so each report is where a cancelled one stops.
            val job = currentCoroutineContext()[Job]
            val report = { done: Float ->
                job?.ensureActive()
                progress(done)
            }
            val failure =
                try {
                    write(report)
                    report(1f)
                    return@withContext
                } catch (e: CancellationException) {
                    e
                } catch (e: Exception) {
                    failureOf(e, source, TAG)
                } catch (e: OutOfMemoryError) {
                    // What the book took is let go of with it, so kendai carries on.
                    ConvertException(ConvertFailure.TooBig, e)
                } catch (e: StackOverflowError) {
                    // Markup nested deeper than reading it can go, as only a damaged book's is.
                    ConvertException(ConvertFailure.Damaged, e)
                }
            to.delete()
            throw failure
        }

    /** Packs [book], read already, into [to] as the rest of the work. */
    private fun pack(book: WebBook, to: File, report: (Float) -> Unit) {
        EpubPacker.pack(book, to) { report(READING + (1 - READING) * it) }
    }

    private companion object {
        const val TAG = "BookConverter"

        /**
         * How much of the work writing a book up as web pages is; packing it as an EPUB is the
         * rest.
         */
        const val READING = 0.9f
    }
}

/**
 * Whether a book in [from], saved as one in [into] without Clean up moving its pages, has the same
 * pages, one for one: written in its own format, or a comic converted to a CBZ, its pictures copied
 * as they are.
 */
internal fun samePages(from: BookFormat?, into: BookFormat?): Boolean =
    from == into || from?.kind == BookKind.Comic && into?.kind == BookKind.Comic

/**
 * Why [source] wasn't converted or cleaned up, as [e] says; one nobody foresaw is noted down under
 * [tag].
 */
internal fun failureOf(e: Throwable, source: File, tag: String): ConvertException {
    val why =
        when {
            e is ConvertException -> e.why
            e !is IOException -> {
                // Not trouble with the file, but a book nobody foresaw: worth noting down.
                Log.w(tag, "Couldn't convert ${source.name}", e)
                ConvertFailure.Damaged
            }
            e.noSpace -> ConvertFailure.NoSpace
            !source.isFile -> ConvertFailure.Missing
            else -> ConvertFailure.Damaged
        }
    return ConvertException(why, e)
}

/** Whether this happened because the device's storage is full, as Android's messages say. */
internal val IOException.noSpace: Boolean
    get() =
        generateSequence<Throwable>(this) { it.cause }
            .any { it.message?.contains("ENOSPC") == true }
