package io.github.frankgrobbelaar.kendai.books

import android.content.Context
import io.github.frankgrobbelaar.kendai.convert.BookConverter
import io.github.frankgrobbelaar.kendai.convert.ConvertException
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.convert.ConvertedBooks
import io.github.frankgrobbelaar.kendai.convert.MAX_DOCUMENT_BYTES
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import io.legere.pdfiumandroid.api.PdfPasswordException
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.isRestricted
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.resource.TransformingContainer
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser

/** Why a book didn't open, in terms the reader can put into words. */
enum class OpenFailure {
    /** The file isn't where the library last found it. */
    Missing,

    /** Kendai doesn't read this format, or this kind of book in it, yet. */
    NotYet,

    /** The file is damaged, or isn't what its name says. */
    Damaged,

    /** The book is locked with DRM, which kendai doesn't open. */
    Locked,

    /** The PDF is locked with a password, and none was given, or not that one. */
    Password,

    /** The book has to be converted to open, and there's no room left for that. */
    NoSpace,

    /** The book has to be converted to open, and is too big for the memory kendai has. */
    TooBig,
}

/** A book opened, or why it couldn't be. */
sealed interface Opening<out T> {
    /** The caller closes [book] when it's done with it. */
    class Ready<out T>(val book: T) : Opening<T>

    data class Failed(val why: OpenFailure) : Opening<Nothing>
}

/**
 * Opens book files: EPUBs with Readium's streamer, which reads them as publications, books in
 * formats Readium doesn't read as EPUBs [converted] from them, and PDFs and comics as fixed pages.
 * Only the formats kendai has a reader for open; the rest say they're not read yet. A plain-text
 * guide opens in the guide reader, or as a book, converted from its words ([openAsBook]).
 */
class BookOpener(
    context: Context,
    /** Where comics keep the pictures read from archives that are read front to back. */
    private val pagesCache: File = File(context.cacheDir, "pages"),
    /** Where PDFBox keeps what it reads of a PDF, to say where its links go ([PdfLinkSpots]). */
    private val linksCache: File = File(context.cacheDir, "pdf-links"),
    private val converted: ConvertedBooks =
        ConvertedBooks(File(context.cacheDir, "converted"), BookConverter()),
    /**
     * The guides kendai reads, as the guide reader opens them, for one read as a book; the guide
     * reader's own, so a guide's index and copy are kept by one at a time.
     */
    val guides: Guides = Guides(File(context.cacheDir, "guides")),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    // Books are read from their own files only: nothing they point to online is fetched.
    private val assets = AssetRetriever(context.contentResolver, OfflineHttpClient)
    private val opener =
        PublicationOpener(
            DefaultPublicationParser(context, OfflineHttpClient, assets, pdfFactory = null)
        )

    /** This run of kendai's caches start with it, so leftovers from earlier runs can go. */
    private val run = UUID.randomUUID().toString()
    private val comicsOpened = AtomicInteger()

    /**
     * Opens an EPUB with Readium, or a book in another format as an EPUB converted from it. The
     * first conversion can take a while, telling [progress] how far it's got, from 0 to 1, and
     * stops with a CancellationException once whatever asked stops waiting. The book itself is
     * opened in full even then, so it can be closed again: whatever asked closes it if it no longer
     * wants it. While it's open, each file in it that it doesn't have, or can't read, is told to
     * [failed] ([BookFiles]).
     */
    suspend fun open(
        path: String,
        failed: (Url) -> Unit = {},
        progress: (Float) -> Unit = {},
    ): Opening<Publication> = opened(withContext(io) { epubOf(File(path), progress) }, failed)

    /**
     * Opens the plain-text guide at [path] as a book, as [open] opens one converted from another
     * format: an EPUB of its words, read as Markdown's are, in the encoding the guide reader reads
     * them in, from the guide itself or the copy in UTF-8 it reads ([Guides]), made now if the
     * guide's never been opened.
     */
    suspend fun openAsBook(
        path: String,
        failed: (Url) -> Unit = {},
        progress: (Float) -> Unit = {},
    ): Opening<Publication> = opened(bookOf(File(path), progress), failed)

    /** The EPUB [readable] says, opened with Readium, as [open] says, or why it wasn't. */
    private suspend fun opened(readable: Readable, failed: (Url) -> Unit): Opening<Publication> {
        val epub =
            when (readable) {
                is Readable.Failed -> return Opening.Failed(readable.why)
                is Readable.Ready -> readable.epub
            }
        return withContext(NonCancellable) { withContext(io) { openWithReadium(epub, failed) } }
    }

    /**
     * The EPUB to open for [file]: the file itself, or one converted from it, telling [progress]
     * how far the conversion has got.
     */
    private suspend fun epubOf(file: File, progress: (Float) -> Unit): Readable {
        val format = BookFormat.of(file.name)
        return when {
            !file.isFile -> Readable.Failed(OpenFailure.Missing)
            format == BookFormat.Epub -> Readable.Ready(file)
            format != null && converted.converts(format) -> converted(file, progress)
            else -> Readable.Failed(OpenFailure.NotYet)
        }
    }

    private suspend fun converted(file: File, progress: (Float) -> Unit): Readable = convertedBy {
        converted.epubOf(file, Fingerprint.of(file), progress)
    }

    /**
     * The guide in [file] as an EPUB: the one kept, or else one converted now ([convertedGuide]),
     * unless it's too big to read as a book.
     */
    private suspend fun bookOf(file: File, progress: (Float) -> Unit): Readable {
        val fingerprint =
            try {
                withContext(io) { Fingerprint.of(file) }
            } catch (_: IOException) {
                return Readable.Failed(OpenFailure.Missing)
            }
        val kept = converted.keptBookOf(fingerprint)
        return when {
            kept != null -> Readable.Ready(kept)
            withContext(io) { tooBigAsBook(file) } -> Readable.Failed(OpenFailure.TooBig)
            else -> convertedGuide(file, fingerprint, progress)
        }
    }

    /**
     * The guide in [file], known by its [fingerprint], converted now from the text the guide reader
     * reads, telling [progress] how far it's got: reading the guide through first, if it's never
     * been opened, then converting it.
     */
    private suspend fun convertedGuide(
        file: File,
        fingerprint: String,
        progress: (Float) -> Unit,
    ): Readable {
        // Reading it through takes the first share of the time, if it has to be.
        var share = 0f
        val opening =
            guides.open(
                file.path,
                fingerprint,
                onReading = { share = READ_SHARE },
                onProgress = { progress(share * it) },
            )
        val guide =
            when (opening) {
                is Opening.Failed -> return Readable.Failed(opening.why)
                is Opening.Ready -> opening.book
            }
        // Only which file it reads, and in what, is wanted of it.
        val (text, charset) = guide.use { it.file to it.index.encoding.charset }
        return convertedBy {
            converted.bookOf(file, text, charset, fingerprint) {
                progress(share + (1 - share) * it)
            }
        }
    }

    /**
     * Whether the guide in [file] is too big to read as a book, told before it's read through: its
     * words are read whole, as a document's are ([MAX_DOCUMENT_BYTES]), from the guide itself or
     * its copy in UTF-8, which is no shorter than the guide, but for one in UTF-16, half as long at
     * the least. One gone meanwhile is left for the guide reader to find gone.
     */
    private fun tooBigAsBook(file: File): Boolean {
        val length = file.length()
        return try {
            length > MAX_DOCUMENT_BYTES && (length > 2L * MAX_DOCUMENT_BYTES || !isUtf16(file))
        } catch (_: IOException) {
            false
        }
    }

    /** The EPUB [convert] makes, or why it couldn't. */
    private suspend fun convertedBy(convert: suspend () -> File): Readable =
        try {
            Readable.Ready(convert())
        } catch (e: ConvertException) {
            Readable.Failed(
                when (e.why) {
                    ConvertFailure.Missing -> OpenFailure.Missing
                    ConvertFailure.Damaged -> OpenFailure.Damaged
                    ConvertFailure.NoSpace -> OpenFailure.NoSpace
                    ConvertFailure.TooBig -> OpenFailure.TooBig
                    ConvertFailure.Locked -> OpenFailure.Locked
                    ConvertFailure.Password -> OpenFailure.Password
                    // PDFs open as pages, not converted, only Clean up leaves pages out, shrinks
                    // and recognises text, only a job saves or minds what was chosen for its book,
                    // and a book opened is on the phone, so these don't come up.
                    ConvertFailure.NoText,
                    ConvertFailure.Blank,
                    ConvertFailure.NotSmaller,
                    ConvertFailure.NoLanguage,
                    ConvertFailure.NoRecogniser,
                    ConvertFailure.NotSaved,
                    ConvertFailure.NotFetched,
                    ConvertFailure.Changed -> OpenFailure.Damaged
                }
            )
        } catch (_: IOException) {
            // Gone or locked since it was listed, as its fingerprint was read.
            Readable.Failed(OpenFailure.Missing)
        }

    /**
     * Opens a PDF or a comic as its pages: a PDF locked with a password with [password], which is
     * only needed to open it. A comic's first read through its archive, which can take a while,
     * says how far it's got ([listed]), and stops with a CancellationException once the book is no
     * longer [wanted].
     */
    suspend fun openPages(
        path: String,
        wanted: () -> Boolean = { true },
        password: String? = null,
        listed: (Float) -> Unit = {},
    ): Opening<PagedBook> =
        withContext(io) {
            val file = File(path)
            val format = BookFormat.of(file.name)
            when {
                !file.isFile -> Opening.Failed(OpenFailure.Missing)
                format == BookFormat.Pdf -> openPdf(file, password)
                format in COMICS -> openComic(file, wanted, listed)
                else -> Opening.Failed(OpenFailure.NotYet)
            }
        }

    /**
     * Deletes what comics, and PDFBox reading PDFs' links, kept in earlier runs of kendai, which
     * can't have closed them if it was stopped while they were open.
     */
    suspend fun clearLeftovers() =
        withContext(io) {
            for (cache in listOf(pagesCache, linksCache)) {
                cache
                    .listFiles()
                    ?.filterNot { it.name.startsWith(run) }
                    ?.forEach { it.deleteRecursively() }
            }
        }

    /**
     * The book with its chapters served as Readium needs them ([asServed]), told by the media types
     * its manifest gives them, as Readium's reader tells which files to write into; and its files
     * safe to ask for once it's closed, those it doesn't have, or can't read, told to [failed]. The
     * types are looked up for every file Readium asks for, so they're gathered once, as Readium's
     * reader gathers its own, rather than looked for through the manifest each time.
     */
    private fun Publication.Builder.served(failed: (Url) -> Unit) {
        val mediaTypes =
            (manifest.readingOrder + manifest.resources).associate { it.url() to it.mediaType }
        val served =
            TransformingContainer(container) { url, file -> asServed(url, mediaTypes[url], file) }
        container = BookFiles(served, failed)
    }

    /**
     * Opens a file in a format Readium reads. If it can't, the file isn't what its name says, or is
     * damaged; if it's locked with DRM, Readium only reads it as far as its contents. The file is
     * closed again unless it opens, even when the opening is cancelled. Its files that it doesn't
     * have, or can't read, are told to [failed].
     */
    private suspend fun openWithReadium(file: File, failed: (Url) -> Unit): Opening<Publication> {
        val asset =
            assets.retrieve(file).getOrElse {
                return Opening.Failed(OpenFailure.Damaged)
            }
        val opened =
            try {
                opener.open(
                    asset,
                    allowUserInteraction = false,
                    onCreatePublication = { served(failed) },
                )
            } catch (cancelled: CancellationException) {
                asset.close()
                throw cancelled
            }
        val publication = opened.getOrElse {
            asset.close()
            return Opening.Failed(OpenFailure.Damaged)
        }
        if (publication.isRestricted) {
            publication.close()
            return Opening.Failed(OpenFailure.Locked)
        }
        return Opening.Ready(publication)
    }

    /** Opens a PDF, with [password] if it's locked with one: it fails for Password if it isn't. */
    private suspend fun openPdf(file: File, password: String?): Opening<PagedBook> {
        if (Container.of(file) != Container.Pdf) return Opening.Failed(OpenFailure.Damaged)
        val book =
            try {
                PdfBook.open(file, password, File(linksCache, run))
            } catch (_: PdfPasswordException) {
                return Opening.Failed(OpenFailure.Password)
            } catch (_: IOException) {
                return Opening.Failed(OpenFailure.Damaged)
            }
        return ready(book)
    }

    private suspend fun openComic(
        file: File,
        wanted: () -> Boolean,
        listed: (Float) -> Unit,
    ): Opening<PagedBook> {
        val cache = File(pagesCache, "$run-${comicsOpened.incrementAndGet()}")
        var archive: ComicArchive? = null
        try {
            archive = ComicArchives.open(file, cache, listed, wanted)
        } catch (_: IOException) {
            return Opening.Failed(OpenFailure.Damaged)
        } finally {
            // A comic that didn't open, or whose opening was stopped, keeps nothing.
            if (archive == null) cache.deleteRecursively()
        }
        return ready(Comic(archive))
    }

    /** [book], unless it has no pages to show, as a damaged file or an archive of no pictures. */
    private suspend fun ready(book: PagedBook): Opening<PagedBook> {
        if (book.pageCount > 0) return Opening.Ready(book)
        book.close()
        return Opening.Failed(OpenFailure.Damaged)
    }

    /** An EPUB Readium can open, or why there isn't one. */
    private sealed interface Readable {
        class Ready(val epub: File) : Readable

        class Failed(val why: OpenFailure) : Readable
    }

    private companion object {
        val COMICS = setOf(BookFormat.Cbz, BookFormat.Cbr, BookFormat.Cb7, BookFormat.Cbt)

        /**
         * How much of the time a guide is first read as a book in is reading it through for the
         * guide reader, as it's read through once; the rest is converting it.
         */
        const val READ_SHARE = 1f / 3
    }
}
