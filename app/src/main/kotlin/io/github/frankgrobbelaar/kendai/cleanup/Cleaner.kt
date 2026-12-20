package io.github.frankgrobbelaar.kendai.cleanup

import android.graphics.Bitmap
import io.github.frankgrobbelaar.kendai.convert.CbzWriter
import io.github.frankgrobbelaar.kendai.convert.ConvertException
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.convert.failureOf
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** What a Clean up job does with its book. */
fun interface Cleaner {
    /**
     * Cleans up [source], a book in [format], as [cleanup] says, writing the new book to [to]: the
     * pages it made, each from one of the original's. Tells [progress] how far it's got. Throws a
     * [ConvertException] saying why it couldn't, and stops when it's cancelled.
     */
    suspend fun clean(
        source: File,
        format: BookFormat,
        cleanup: Cleanup,
        to: File,
        progress: (CleanProgress) -> Unit,
    ): List<Piece>
}

/**
 * How far cleaning up a book has got: how much is [done], from 0 to 1, and while its text is being
 * recognised, the page it's [reading].
 */
data class CleanProgress(val done: Float, val reading: Reading? = null)

/** Recognising the text on [page], counting from 1, of [pages]. */
data class Reading(val page: Int, val pages: Int)

/**
 * Cleans up PDFs and comics, page by page, with what it needs meanwhile in a scratch folder beside
 * the new book. A PDF whose pages aren't drawn again keeps them as they are ([PdfRearranger]);
 * otherwise each page is drawn, fixed and written into a new PDF ([PdfPagesWriter]). A comic is
 * zipped again as a CBZ, each page nothing changes keeping its own picture. Books are opened with
 * [open], given the book, its format and the scratch folder, and their text is read, if it's to be,
 * by what [recogniser] opens for the languages it's in.
 */
class BookCleaner
internal constructor(
    private val mostPixels: Int = MOST_PIXELS,
    private val recogniser: (List<String>) -> TextRecogniser = NO_RECOGNISER,
    private val open: suspend (File, BookFormat, File) -> PageSource,
) : Cleaner {
    /**
     * Drawing pages and pictures with no more than [mostPixels] each, as [mostPixelsFor] says, and
     * reading text with what [recogniser] opens.
     */
    constructor(
        mostPixels: Int = MOST_PIXELS,
        recogniser: (List<String>) -> TextRecogniser = NO_RECOGNISER,
    ) : this(
        mostPixels,
        recogniser,
        { file, format, scratch -> PageSource.open(file, format, scratch, mostPixels) },
    )

    override suspend fun clean(
        source: File,
        format: BookFormat,
        cleanup: Cleanup,
        to: File,
        progress: (CleanProgress) -> Unit,
    ): List<Piece> =
        withContext(Dispatchers.IO) {
            val scratch =
                File(to.parentFile, SCRATCH).apply {
                    deleteRecursively()
                    mkdirs()
                }
            try {
                cleaned(source, format, cleanup, to, scratch, progress)
            } finally {
                scratch.deleteRecursively()
            }
        }

    /**
     * [cleanPages] for [source], opened here: whatever goes wrong takes [to] away again and, unless
     * it was stopping, says why the book wasn't cleaned up.
     */
    // Books are whatever people have on their devices. One that Clean up, PDFium or PDFBox trips
    // over in a way nobody foresaw, even a page tree looping back on itself until the stack runs
    // out, is a damaged book, not a reason for kendai to stop.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun cleaned(
        source: File,
        format: BookFormat,
        cleanup: Cleanup,
        to: File,
        scratch: File,
        progress: (CleanProgress) -> Unit,
    ): List<Piece> {
        val failure =
            try {
                // An EPUB's or an FB2's details are all Clean up changes in it.
                if (format == BookFormat.Epub || format == BookFormat.Fb2) {
                    val details = checkNotNull(cleanup.details) { "Nothing to change" }
                    DetailsWriter.write(source, format, details, to, scratch) {
                        progress(CleanProgress(it))
                    }
                    return emptyList()
                }
                return pagesCleaned(source, format, cleanup, to, scratch, progress)
            } catch (e: CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                // What the pages took is let go of with them, so kendai carries on.
                ConvertException(ConvertFailure.TooBig, e)
            } catch (e: Throwable) {
                failureOf(e, source, TAG)
            }
        to.delete()
        throw failure
    }

    /**
     * [cleanPages] for [source], a book in [format] opened here; or, if all [cleanup] does is write
     * its details, those alone, every page made as it was.
     */
    private suspend fun pagesCleaned(
        source: File,
        format: BookFormat,
        cleanup: Cleanup,
        to: File,
        scratch: File,
        progress: (CleanProgress) -> Unit,
    ): List<Piece> {
        val pages = open(source, format, scratch)
        try {
            val details = cleanup.details
            if (
                details != null && DetailsWriter.writes(format) && cleanup.detailsAlone(pages.count)
            ) {
                DetailsWriter.write(source, format, details, to, scratch) {
                    progress(CleanProgress(it))
                }
                return List(pages.count) { Piece(it) }
            }
            val kept = keptFor(source, to)
            return cleanPages(
                source,
                pages,
                cleanup,
                to,
                scratch,
                mostPixels,
                recogniser,
                kept,
                progress,
            )
        } finally {
            withContext(NonCancellable) { pages.close() }
        }
    }

    private companion object {
        const val TAG = "BookCleaner"

        /**
         * Where what's made of [source] is kept beside [to], in the job's folder, for a paused job
         * to carry on from: in a folder named by its fingerprint, so a book changed since, as a
         * server's fetched again may be, isn't made of pages of both, and what was made of it
         * before goes.
         */
        fun keptFor(source: File, to: File): File {
            val made = File(to.parentFile, MADE)
            val fingerprint = Fingerprint.of(source)
            made.listFiles()?.filter { it.name != fingerprint }?.forEach { it.deleteRecursively() }
            return File(made, fingerprint)
        }
    }
}

/**
 * Cleans up [source], whose [pages] are open, as [cleanup] says, into [to], with scratch files in
 * [scratch], pictures shrunk in place decoded with no more than [mostPixels], and text read by what
 * [recogniser] opens, which is closed once it's done or stopped: the pages it made. The pages made
 * and the text read are kept on the way, for a paused job to carry on from, in [kept], or else
 * beside [to]. Tells [progress] how far it's got.
 */
internal suspend fun cleanPages(
    source: File,
    pages: PageSource,
    cleanup: Cleanup,
    to: File,
    scratch: File,
    mostPixels: Int = MOST_PIXELS,
    recogniser: (List<String>) -> TextRecogniser = NO_RECOGNISER,
    kept: File? = null,
    progress: (CleanProgress) -> Unit,
): List<Piece> {
    val work = Work(cleanup, pages.count, to, scratch, kept, mostPixels, recogniser, progress)
    val made = work.use {
        when (pages) {
            is PdfPages -> work.pdf(source, pages)
            is ComicPageSource -> work.comic(pages)
            else -> error("Clean up can't read $source")
        }
    }
    // Whole, nothing needs the pages made or the text read on the way again.
    work.forgetMade()
    // Shrinking all it did, it offers nothing that isn't smaller.
    if (shrinksAlone(cleanup, pages.count, made) && to.length() >= source.length()) {
        throw ConvertException(ConvertFailure.NotSmaller)
    }
    return made
}

/**
 * Whether Shrink is all that changed a book of [count] pages into [made], whatever else was chosen:
 * nothing else drew its pages again or read their text, and every page is kept, whole and in its
 * place.
 */
private fun shrinksAlone(cleanup: Cleanup, count: Int, made: List<Piece>): Boolean =
    cleanup.details == null &&
        cleanup.fixes.shrink &&
        !cleanup.fixes.redraws &&
        !cleanup.fixes.recognise &&
        made.size == count &&
        made.withIndex().all { (i, piece) ->
            piece.page == i && piece.half == null && piece.cut.whole
        }

/**
 * Cleaning up one book of [count] pages as [cleanup] says, into [to], its text read, if it's to be,
 * by what [recogniser] opens the first time it's needed, until the last page is read or this is
 * closed. What it makes on the way is kept in [kept], or else beside [to], for a paused job to
 * carry on from.
 */
private class Work(
    val cleanup: Cleanup,
    val count: Int,
    val to: File,
    val scratch: File,
    kept: File?,
    val mostPixels: Int,
    val recogniser: (List<String>) -> TextRecogniser,
    val progress: (CleanProgress) -> Unit,
) : Closeable {
    private val fixes = cleanup.fixes
    private val fixer = PageFixer(fixes)
    private var reader: TextRecogniser? = null

    /**
     * The text of the pictures read so far is kept here, with what's made of the book in the job's
     * folder, so a paused job doesn't read them again.
     */
    private val texts = File(kept ?: to.parentFile, TEXTS)
    private var reads = 0

    /** The pages made so far, kept as [texts] are, so a paused job doesn't make them again. */
    private val pages = File(kept ?: to.parentFile, PAGES)

    /** Whether pages are looked at before they're kept: to straighten, crop, split or leave out. */
    private val looks = fixes.straighten || fixes.crop || fixes.split || fixes.dropBlank

    suspend fun pdf(file: File, pdf: PdfPages): List<Piece> {
        if (!fixes.redraws) {
            val shares = Shares.of(fixes, looks)
            val kept = keptPages(pdf, shares.looking)
            val read = if (fixes.recognise) readsKept(pdf, kept.size, shares) else null
            PdfRearranger.rearrange(
                file,
                kept.map { it.first },
                to,
                scratch,
                fixes.shrink,
                mostPixels,
                text = { index, page -> read?.invoke(index, page) },
                details = cleanup.details,
            ) {
                progress(CleanProgress(1 - shares.shrinking + shares.shrinking * it))
            }
            return kept.map { it.second }
        }
        val made = mutableListOf<Piece>()
        val done = MadePages(pages, MadePdfPiece.serializer())
        PdfPagesWriter(scratch, shrunk = fixes.shrink).use { writer ->
            eachPage(reads = fixes.recognise) { index, planned ->
                // Their text was read in turn with the rest.
                val pieces =
                    done.of(index)?.also { if (fixes.recognise) reads += it.size }
                        ?: pdfPieces(pdf, writer, index, planned).also { done.keep(index, it) }
                for ((piece, bytes) in pieces) {
                    val picture = PagePicture(piece.kind, piece.width, piece.height, bytes)
                    writer.add(picture, piece.dpi, piece.text)
                    made += piece.piece
                }
            }
            doneReading()
            if (made.isEmpty()) throw ConvertException(ConvertFailure.Blank)
            val map = PageMap(made)
            writer.outline(pdf.outline()) { map.pageOf(it) }
            val details = cleanup.details
            writer.details(
                title = details?.title ?: pdf.title,
                author =
                    if (details?.author != null) details.author.ifBlank { null } else pdf.author,
            )
            writer.save(to)
        }
        return made
    }

    /**
     * The pieces [planned]'s page of [pdf], the [index]th planned, is kept as, cleaned up, with
     * their pictures as [writer] keeps them, and the text read on them if it's to be.
     */
    private suspend fun pdfPieces(
        pdf: PdfPages,
        writer: PdfPagesWriter,
        index: Int,
        planned: PlannedPage,
    ): List<Pair<MadePdfPiece, ByteArray>> {
        val pieces = cleaned(pdf, planned, plansFor(pdf, planned))
        return pieces.mapIndexed { at, piece ->
            val text =
                if (!fixes.recognise) null
                else
                    textOf(piece.cleaned.picture, piece.dpi) { read ->
                        // Drawing the page takes the first of its progress, and reading its
                        // pieces, one after the other, the rest.
                        val page = READ_FROM + (1 - READ_FROM) * (at + read) / pieces.size
                        progress(reading((index + page) / cleanup.pages.size, planned.page))
                    }
            val picture = writer.encode(piece.cleaned)
            val made =
                MadePdfPiece(
                    piece.piece,
                    picture.kind,
                    picture.width,
                    picture.height,
                    piece.dpi,
                    text,
                )
            made to picture.bytes
        }
    }

    /**
     * Reads the text on each of the [pieces] of [pdf]'s pages kept as they are, by its index among
     * them, as it's shown, turned but whole, drawn at no more than 300 dpi, in the progress
     * [shares] give reading. A page's halves, one after the other, are read once.
     */
    private fun readsKept(
        pdf: PdfPages,
        pieces: Int,
        shares: Shares,
    ): suspend (Int, KeptPage) -> PageText {
        var last: Pair<Pair<Int, Int>, PageText>? = null
        return { index, kept ->
            val tell = { read: Float ->
                val done = shares.looking + shares.reading * (index + read) / pieces
                progress(reading(done, kept.page))
            }
            tell(0f)
            val page = kept.page to kept.turns
            // Drawn without its annotations, notes, stamps and form fields' looks, which the page
            // keeps as they are, so their words aren't read as its own.
            val text =
                last?.takeIf { it.first == page }?.second
                    ?: pdf.draw(kept.page, shrunk = true, annotations = false).let {
                        textOf(it.picture.turned(kept.turns), it.dpi, tell)
                    }
            last = page to text
            if (index == pieces - 1) doneReading()
            tell(1f)
            text
        }
    }

    /**
     * The text in [picture], drawn at [dpi], as the recogniser reads it, telling [progress] how far
     * it's got through it. It's read as it's drawn: a PDF's pages are drawn at no more than 400
     * dpi, which Tesseract reads as well as it reads 300, if a little slower.
     */
    private suspend fun textOf(picture: Picture, dpi: Float, progress: (Float) -> Unit): PageText {
        val number = reads++
        kept(number, picture)?.let {
            progress(1f)
            return it
        }
        val engine = reader ?: recogniser(cleanup.languages).also { reader = it }
        val lines = engine.read(picture.luminance(), dpi, progress)
        return PageText(lines, picture.width, picture.height).also { keep(number, it) }
    }

    /**
     * The text read on the [picture] that was the [number]th read, if an earlier run, paused or
     * stopped, kept it: the pictures come in the same order every run, so one that's the same size
     * is the same one.
     */
    private fun kept(number: Int, picture: Picture): PageText? {
        val file = File(texts, number.toString())
        if (!file.isFile) return null
        val text =
            try {
                Json.decodeFromString<PageText>(file.readText())
            } catch (_: SerializationException) {
                // Half a file, as a stop can leave; the page is read again.
                return null
            }
        return text.takeIf { it.width == picture.width && it.height == picture.height }
    }

    /** Keeps the [text] of the [number]th picture read, for a run that carries on from here. */
    private fun keep(number: Int, text: PageText) {
        texts.mkdirs()
        val part = File(texts, "$number.part")
        part.writeText(Json.encodeToString(text))
        if (!part.renameTo(File(texts, number.toString()))) {
            throw IOException("Couldn't keep the text of picture $number")
        }
    }

    /** Lets what earlier runs kept go, once the pages are whole. */
    fun forgetMade() {
        texts.deleteRecursively()
        pages.deleteRecursively()
    }

    /**
     * Progress [done] of the way, reading the text on the book's [page], counting from 0, of its
     * own [count]: whichever pages are planned or kept, and its halves once if it's split.
     */
    private fun reading(done: Float, page: Int) = CleanProgress(done, Reading(page + 1, count))

    /**
     * Lets the recogniser go, once the last page is read, so its native memory is free for what's
     * left, shrinking pictures and writing the PDF, on an e-ink reader with little to spare.
     */
    private fun doneReading() {
        reader?.close()
        reader = null
    }

    override fun close() = doneReading()

    /**
     * Each of [pdf]'s pages looked at small, to crop, split or leave out, as it will be kept, and
     * the page each becomes. Looking at them all takes [share] of the progress.
     */
    private suspend fun keptPages(pdf: PdfPages, share: Float): List<Pair<KeptPage, Piece>> {
        val kept = mutableListOf<Pair<KeptPage, Piece>>()
        eachPage(share) { _, planned ->
            for (plan in plansFor(pdf, planned)) {
                kept +=
                    KeptPage(planned.page, planned.turns, plan.keep.within(plan.part)) to
                        Piece(planned.page, plan.half, plan.cut(planned.turns))
            }
        }
        if (kept.isEmpty()) throw ConvertException(ConvertFailure.Blank)
        return kept
    }

    suspend fun comic(comic: ComicPageSource): List<Piece> {
        val made = mutableListOf<Piece>()
        val done = MadePages(pages, MadeComicPiece.serializer())
        // Split in two, each page could be two.
        CbzWriter(to, most = cleanup.pages.size * 2).use { cbz ->
            eachPage { index, planned ->
                val pieces =
                    done.of(index) ?: comicPages(comic, planned).also { done.keep(index, it) }
                for ((piece, bytes) in pieces) {
                    cbz.add(
                        if (piece.own) comic.bytes(piece.piece.page) else bytes,
                        piece.extension,
                    )
                    made += piece.piece
                }
            }
            if (made.isEmpty()) throw ConvertException(ConvertFailure.Blank)
            val info = comic.comicInfo?.let { comicInfoFor(it, cbz.count) }
            val details = cleanup.details
            val cover =
                (details?.cover as? NewCover.Page)?.let { page ->
                    // The first piece of the page chosen, if it's kept.
                    made.indexOfFirst { it.page == page.index }.takeIf { it >= 0 }
                }
            (if (details != null) comicInfoWith(info, details, cover) else info)?.let(
                cbz::comicInfo
            )
        }
        return made
    }

    /**
     * The pages [planned]'s comic page is kept as, each with its picture's bytes: its own picture,
     * whose bytes are left to be read from the comic, if nothing changes it, or if Shrink alone
     * does and that's no smaller in the CBZ; or drawn again.
     */
    private suspend fun comicPages(
        comic: ComicPageSource,
        planned: PlannedPage,
    ): List<Pair<MadeComicPiece, ByteArray>> {
        val page = planned.page
        val plans = plansFor(comic, planned)
        val unchanged = asItIs(planned, plans)
        val own = MadeComicPiece(Piece(page), comic.extension(page), own = true) to NOTHING
        if (unchanged && !(fixes.shrink && comic.oversized(page))) return listOf(own)
        val quality = qualityOf(comic, page)
        return cleaned(comic, planned, plans).map { piece ->
            val encoded = encoded(piece.cleaned, quality, webp = comic.extension(page) == WEBP)
            // A page Shrink alone changes stays as it was if that's no bigger in the CBZ, where a
            // picture that deflates well is deflated.
            val ownSize =
                if (unchanged) sizeInCbz(comic.bytes(page) to comic.extension(page)) else null
            if (ownSize != null && ownSize <= sizeInCbz(encoded)) own
            else MadeComicPiece(piece.piece, encoded.second, own = false) to encoded.first
        }
    }

    /**
     * The pieces of [planned]'s page kept, as [plans] says, cleaned up. The page is drawn as big as
     * it's saved, if any piece of it is kept, and let go of before they're saved, as it's often
     * most of the memory the job has.
     */
    private suspend fun cleaned(
        pages: PageSource,
        planned: PlannedPage,
        plans: List<PiecePlan>,
    ): List<CleanedPiece> {
        if (plans.isEmpty()) return emptyList()
        val page = drawn(pages, planned)
        return plans.map {
            val piece = Piece(planned.page, it.half, it.cut(planned.turns))
            CleanedPiece(piece, fixer.draw(page.picture, it, page.dpi), page.dpi)
        }
    }

    /**
     * The pieces [planned]'s page is kept as, without the blank ones if they're left out: as
     * looking at it turned as it's planned, drawn about 1,600 pixels long, finds them, as the
     * screen does, so they're the pages it said; or the whole page, if nothing needs a look.
     */
    private suspend fun plansFor(pages: PageSource, planned: PlannedPage): List<PiecePlan> {
        if (!looks) return listOf(PiecePlan(null, Share.Whole, 0f, Share.Whole, blank = false))
        val small = pages.draw(planned.page, LOOK_SIDE)
        val plans = fixer.look(small.picture.turned(planned.turns), small.dpi, cleanup.rightToLeft)
        return if (fixes.dropBlank && !planned.keepBlank) plans.filterNot { it.blank } else plans
    }

    /**
     * Whether [planned]'s page is kept as it is, its own picture: [plans] keeps all of it, in one
     * piece, and nothing turns it or draws it again.
     */
    private fun asItIs(planned: PlannedPage, plans: List<PiecePlan>): Boolean {
        val plan = plans.singleOrNull() ?: return false
        return plan.part == Share.Whole &&
            plan.keep == Share.Whole &&
            planned.turns == 0 &&
            !fixes.redraws
    }

    /** [planned]'s page drawn as big as it's saved, and turned, the page as drawn let go of. */
    private suspend fun drawn(pages: PageSource, planned: PlannedPage): DrawnPage {
        val drawn = pages.draw(planned.page, shrunk = fixes.shrink)
        return DrawnPage(drawn.picture.turned(planned.turns), drawn.dpi)
    }

    /**
     * Does [action] with each page in turn, by its index among those planned, saying how far it's
     * got, until it's cancelled. If it [reads] their text too, it says which page it's reading from
     * the moment it starts on one.
     */
    private suspend fun eachPage(
        share: Float = 1f,
        reads: Boolean = false,
        action: suspend (index: Int, planned: PlannedPage) -> Unit,
    ) {
        val size = cleanup.pages.size
        cleanup.pages.forEachIndexed { i, planned ->
            currentCoroutineContext().ensureActive()
            if (reads) progress(reading(share * i / size, planned.page))
            action(i, planned)
            val done = share * (i + 1f) / size
            progress(if (reads) reading(done, planned.page) else CleanProgress(done))
        }
    }

    /**
     * The quality [comic]'s [page] is drawn again at: a JPEG's own, as near as its quantization
     * tables say, so a page cropped isn't saved bigger than it was; null for a picture kept without
     * losing anything, saved again as a PNG, or as a WebP if it was one.
     */
    private suspend fun qualityOf(comic: ComicPageSource, page: Int): Int? {
        val extension = comic.extension(page)
        val lossless =
            extension in LOSSLESS || extension == WEBP && isLosslessWebp(comic.bytes(page))
        if (lossless) return null
        val own = if (extension in JPEG) Jpeg.qualityOf(comic.bytes(page)) else null
        return own ?: JPEG_QUALITY
    }

    /**
     * [page] as a picture file: a JPEG at [quality], or a WebP if it was one ([webp]), lossless if
     * there's no quality; or a PNG if there's none and it wasn't a WebP, or it's black and white,
     * of grey levels, or of one bit a pixel, if it's grey.
     */
    private fun encoded(page: Cleaned, quality: Int?, webp: Boolean): Pair<ByteArray, String> {
        val png = quality == null && !webp || page is Cleaned.Bilevel
        if (png && page.picture.grey) {
            return GreyPng.of(page.picture.planes[0], bilevel = page is Cleaned.Bilevel) to "png"
        }
        val (format, extension) =
            when {
                png -> Bitmap.CompressFormat.PNG to "png"
                webp && quality == null -> Bitmap.CompressFormat.WEBP_LOSSLESS to WEBP
                webp -> Bitmap.CompressFormat.WEBP_LOSSY to WEBP
                else -> Bitmap.CompressFormat.JPEG to "jpg"
            }
        val bitmap = page.picture.toBitmap()
        try {
            val bytes = ByteArrayOutputStream()
            bitmap.compress(format, quality ?: PNG_QUALITY, bytes)
            return bytes.toByteArray() to extension
        } finally {
            bitmap.recycle()
        }
    }
}

/**
 * Whether [bytes] are a WebP that keeps every pixel as it was: the chunk of its picture, after
 * those an extended one has before it, is a VP8L, not a VP8.
 */
internal fun isLosslessWebp(bytes: ByteArray): Boolean {
    var at = FIRST_CHUNK
    while (at + CHUNK_HEADER <= bytes.size) {
        val name = String(bytes, at, FOURCC, Charsets.US_ASCII)
        if (name == LOSSLESS_WEBP || name == LOSSY_WEBP) return name == LOSSLESS_WEBP
        val size = ByteBuffer.wrap(bytes, at + FOURCC, Int.SIZE_BYTES).order(LITTLE_ENDIAN).int
        if (size !in 0..bytes.size - at) break
        // A chunk of an odd size is padded to an even one.
        at += CHUNK_HEADER + size + size % 2
    }
    return false
}

/** How many bytes a page's [picture], its bytes and extension, takes up in a CBZ. */
private fun sizeInCbz(picture: Pair<ByteArray, String>): Long =
    CbzWriter.sizeInCbz(picture.first, picture.second)

/** A [piece] of a page, [cleaned] up, drawn at [dpi]. */
private class CleanedPiece(val piece: Piece, val cleaned: Cleaned, val dpi: Float)

/**
 * A [piece] of a PDF's page made, but for its picture's bytes: what [kind] of picture it is,
 * [width] by [height] pixels, drawn at [dpi], and the [text] read on it, if any was.
 */
@Serializable
private class MadePdfPiece(
    val piece: Piece,
    val kind: PagePicture.Kind,
    val width: Int,
    val height: Int,
    val dpi: Float,
    val text: PageText?,
)

/**
 * A [piece] of a comic's page made, but for its picture's bytes, with its picture's [extension]:
 * the comic's [own] picture for the page, whose bytes are read from it, or one drawn again.
 */
@Serializable
private class MadeComicPiece(val piece: Piece, val extension: String, val own: Boolean)

/** No bytes, for a comic's own picture, which is read from it. */
private val NOTHING = ByteArray(0)

/**
 * The shares of the progress of a PDF whose pages are kept as they are: [looking] at its pages,
 * [reading] their text, and [shrinking] their pictures, in that order.
 */
private class Shares(val looking: Float, val reading: Float, val shrinking: Float) {
    companion object {
        /** The shares for [fixes], looking at the pages if it [looks]. */
        fun of(fixes: Fixes, looks: Boolean): Shares {
            if (fixes.recognise) {
                // Reading a page's text takes far longer than looking at it or shrinking it.
                val looking = if (looks) READING_LOOK_SHARE else 0f
                val shrinking = if (fixes.shrink) READING_SHRINK_SHARE else 0f
                return Shares(looking, 1 - looking - shrinking, shrinking)
            }
            // Shrinking pictures takes what looking at the pages leaves of the progress: all of it
            // if they aren't looked at, half if they are.
            val looking = if (!fixes.shrink) 1f else if (looks) LOOKING_SHARE else 0f
            return Shares(looking, 0f, 1 - looking)
        }
    }
}

/** No engine to read text with: asked for one, it says the language isn't there. */
private val NO_RECOGNISER: (List<String>) -> TextRecogniser = {
    throw ConvertException(ConvertFailure.NoLanguage)
}

private const val SCRATCH = "scratch"
private const val TEXTS = "texts"
private const val PAGES = "pages"
private const val MADE = "made"

/** The longest side of a page drawn only to be looked at, in pixels, here and on the screen. */
internal const val LOOK_SIDE = 1600

/**
 * The share of the progress looking at a PDF's pages takes when its pictures are shrunk after: an
 * even split, as a scan has a picture a page, and each page is drawn, or its picture decoded, once
 * for each.
 */
private const val LOOKING_SHARE = 0.5f

/** The shares of looking at the pages and shrinking their pictures while their text is read. */
private const val READING_LOOK_SHARE = 0.05f
private const val READING_SHRINK_SHARE = 0.1f

/** How far through a page drawn again it is when its text starts to be read. */
private const val READ_FROM = 0.2f

/**
 * The quality a page drawn again is saved at when its own isn't known, and a cover made smaller.
 */
internal const val JPEG_QUALITY = 90
private const val PNG_QUALITY = 100

/** Picture formats a comic's page is kept in without losing anything. */
private val LOSSLESS = setOf("png", "gif", "bmp")

private val JPEG = setOf("jpg", "jpeg")
private const val WEBP = "webp"

/** Where a WebP's first chunk starts, after its RIFF header, and each chunk's name and size. */
private const val FIRST_CHUNK = 12
private const val CHUNK_HEADER = 8
private const val FOURCC = 4
private const val LOSSLESS_WEBP = "VP8L"
private const val LOSSY_WEBP = "VP8 "

/** Turned [quarters] quarter turns clockwise. */
internal fun Picture.turned(quarters: Int): Picture =
    if (Math.floorMod(quarters, QUARTERS) == 0) this else map { it.turned(quarters) }
