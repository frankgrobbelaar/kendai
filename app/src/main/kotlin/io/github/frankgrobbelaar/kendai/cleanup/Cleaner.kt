package io.github.frankgrobbelaar.kendai.cleanup

import android.graphics.Bitmap
import io.github.frankgrobbelaar.kendai.convert.ConvertException
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.convert.failureOf
import io.github.frankgrobbelaar.kendai.library.BookFormat
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** What a Clean up job does with its book. */
fun interface Cleaner {
    /**
     * Cleans up [source], a book in [format], as [cleanup] says, writing the new book to [to]: the
     * pages it made, each from one of the original's. Tells [progress] how far it's got, from 0 to
     * 1. Throws a [ConvertException] saying why it couldn't, and stops when it's cancelled.
     */
    suspend fun clean(
        source: File,
        format: BookFormat,
        cleanup: Cleanup,
        to: File,
        progress: (Float) -> Unit,
    ): List<Piece>
}

/**
 * Cleans up PDFs and comics, page by page, with what it needs meanwhile in a scratch folder beside
 * the new book. A PDF whose pages aren't drawn again keeps them as they are ([PdfRearranger]);
 * otherwise each page is drawn, fixed and written into a new PDF ([PdfPagesWriter]). A comic is
 * zipped again as a CBZ, each page nothing changes keeping its own picture. Books are opened with
 * [open], given the book, its format and the scratch folder.
 */
class BookCleaner
internal constructor(
    private val mostPixels: Int = MOST_PIXELS,
    private val open: suspend (File, BookFormat, File) -> PageSource,
) : Cleaner {
    /** Drawing pages and pictures with no more than [mostPixels] each, as [mostPixelsFor] says. */
    constructor(
        mostPixels: Int = MOST_PIXELS
    ) : this(
        mostPixels,
        { file, format, scratch -> PageSource.open(file, format, scratch, mostPixels) },
    )

    override suspend fun clean(
        source: File,
        format: BookFormat,
        cleanup: Cleanup,
        to: File,
        progress: (Float) -> Unit,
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
        progress: (Float) -> Unit,
    ): List<Piece> {
        val failure =
            try {
                val pages = open(source, format, scratch)
                try {
                    return cleanPages(source, pages, cleanup, to, scratch, mostPixels, progress)
                } finally {
                    withContext(NonCancellable) { pages.close() }
                }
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

    private companion object {
        const val TAG = "BookCleaner"
    }
}

/**
 * Cleans up [source], whose [pages] are open, as [cleanup] says, into [to], with scratch files in
 * [scratch], and pictures shrunk in place decoded with no more than [mostPixels]: the pages it
 * made. Tells [progress] how far it's got.
 */
internal suspend fun cleanPages(
    source: File,
    pages: PageSource,
    cleanup: Cleanup,
    to: File,
    scratch: File,
    mostPixels: Int = MOST_PIXELS,
    progress: (Float) -> Unit,
): List<Piece> {
    val work = Work(cleanup, to, scratch, mostPixels, progress)
    val made =
        when (pages) {
            is PdfPages -> work.pdf(source, pages)
            is ComicPageSource -> work.comic(pages)
            else -> error("Clean up can't read $source")
        }
    // Shrinking all it did, it offers nothing that isn't smaller.
    if (shrinksAlone(cleanup, pages.count, made) && to.length() >= source.length()) {
        throw ConvertException(ConvertFailure.NotSmaller)
    }
    return made
}

/**
 * Whether Shrink is all that changed a book of [count] pages into [made], whatever else was chosen:
 * nothing else drew its pages again, and every page is kept, whole and in its place.
 */
private fun shrinksAlone(cleanup: Cleanup, count: Int, made: List<Piece>): Boolean =
    cleanup.fixes.shrink &&
        !cleanup.fixes.redraws &&
        made.size == count &&
        made.withIndex().all { (i, piece) ->
            piece.page == i && piece.half == null && piece.cut.whole
        }

/** Cleaning up one book as [cleanup] says, into [to]. */
private class Work(
    val cleanup: Cleanup,
    val to: File,
    val scratch: File,
    val mostPixels: Int,
    val progress: (Float) -> Unit,
) {
    private val fixes = cleanup.fixes
    private val fixer = PageFixer(fixes)

    /** Whether pages are looked at before they're kept: to straighten, crop, split or leave out. */
    private val looks = fixes.straighten || fixes.crop || fixes.split || fixes.dropBlank

    suspend fun pdf(file: File, pdf: PdfPages): List<Piece> {
        if (!fixes.redraws) {
            // Shrinking pictures takes what looking at the pages leaves of the progress: all of it
            // if they aren't looked at, half if they are.
            val looking = if (!fixes.shrink) 1f else if (looks) LOOKING_SHARE else 0f
            val kept = keptPages(pdf, looking)
            PdfRearranger.rearrange(
                file,
                kept.map { it.first },
                to,
                scratch,
                fixes.shrink,
                mostPixels,
            ) {
                progress(looking + (1 - looking) * it)
            }
            return kept.map { it.second }
        }
        val made = mutableListOf<Piece>()
        PdfPagesWriter(scratch, shrunk = fixes.shrink).use { writer ->
            eachPage { planned ->
                for (piece in cleaned(pdf, planned, plansFor(pdf, planned))) {
                    writer.add(piece.cleaned, piece.dpi)
                    made += piece.piece
                }
            }
            if (made.isEmpty()) throw ConvertException(ConvertFailure.Blank)
            val map = PageMap(made)
            writer.outline(pdf.outline()) { map.pageOf(it) }
            writer.details(pdf.title, pdf.author)
            writer.save(to)
        }
        return made
    }

    /**
     * Each of [pdf]'s pages looked at small, to crop, split or leave out, as it will be kept, and
     * the page each becomes. Looking at them all takes [share] of the progress.
     */
    private suspend fun keptPages(pdf: PdfPages, share: Float): List<Pair<KeptPage, Piece>> {
        val kept = mutableListOf<Pair<KeptPage, Piece>>()
        eachPage(share) { planned ->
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
        val digits = maxOf(LEAST_DIGITS, (cleanup.pages.size * 2).toString().length)
        CbzWriter(to, digits).use { cbz ->
            eachPage { planned ->
                for ((piece, picture) in comicPages(comic, planned)) {
                    cbz.add(picture.first, picture.second)
                    made += piece
                }
            }
            if (made.isEmpty()) throw ConvertException(ConvertFailure.Blank)
            comic.comicInfo?.let { cbz.comicInfo(comicInfoFor(it, cbz.count)) }
        }
        return made
    }

    /**
     * The pages [planned]'s comic page is kept as, each with its picture's bytes and extension: its
     * own picture if nothing changes it, or if Shrink alone does and that's no smaller; or drawn
     * again.
     */
    private suspend fun comicPages(
        comic: ComicPageSource,
        planned: PlannedPage,
    ): List<Pair<Piece, Pair<ByteArray, String>>> {
        val page = planned.page
        val plans = plansFor(comic, planned)
        val unchanged = asItIs(planned, plans)
        if (unchanged && !(fixes.shrink && comic.oversized(page))) {
            return listOf(Piece(page) to (comic.bytes(page) to comic.extension(page)))
        }
        val quality = qualityOf(comic, page)
        return cleaned(comic, planned, plans).map { piece ->
            val encoded = encoded(piece.cleaned, quality)
            // A page Shrink alone changes stays as it was if that's no bigger.
            val own = if (unchanged) comic.bytes(page) else null
            val picture =
                if (own != null && own.size <= encoded.first.size) own to comic.extension(page)
                else encoded
            piece.piece to picture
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

    /** Does [action] with each page in turn, saying how far it's got, until it's cancelled. */
    private suspend fun eachPage(share: Float = 1f, action: suspend (PlannedPage) -> Unit) {
        cleanup.pages.forEachIndexed { i, planned ->
            currentCoroutineContext().ensureActive()
            action(planned)
            progress(share * (i + 1f) / cleanup.pages.size)
        }
    }

    /**
     * The quality [comic]'s [page] is drawn again at: a JPEG's own, as near as its quantization
     * tables say, so a page cropped isn't saved bigger than it was; null for a picture kept without
     * losing anything, saved again as a PNG.
     */
    private suspend fun qualityOf(comic: ComicPageSource, page: Int): Int? {
        val extension = comic.extension(page)
        if (extension in LOSSLESS) return null
        val own = if (extension in JPEG) Jpeg.qualityOf(comic.bytes(page)) else null
        return own ?: JPEG_QUALITY
    }

    /**
     * [page] as a picture file: a JPEG at [quality], or a PNG if there's none or it's black and
     * white.
     */
    private fun encoded(page: Cleaned, quality: Int?): Pair<ByteArray, String> {
        val png = quality == null || page is Cleaned.Bilevel
        val bitmap = page.picture.toBitmap()
        try {
            val bytes = ByteArrayOutputStream()
            if (png) bitmap.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, bytes)
            else bitmap.compress(Bitmap.CompressFormat.JPEG, quality, bytes)
            return bytes.toByteArray() to if (png) "png" else "jpg"
        } finally {
            bitmap.recycle()
        }
    }
}

/** A [piece] of a page, [cleaned] up, drawn at [dpi]. */
private class CleanedPiece(val piece: Piece, val cleaned: Cleaned, val dpi: Float)

private const val SCRATCH = "scratch"

/** The longest side of a page drawn only to be looked at, in pixels, here and on the screen. */
internal const val LOOK_SIDE = 1600

/**
 * The share of the progress looking at a PDF's pages takes when its pictures are shrunk after: an
 * even split, as a scan has a picture a page, and each page is drawn, or its picture decoded, once
 * for each.
 */
private const val LOOKING_SHARE = 0.5f
private const val LEAST_DIGITS = 4
private const val JPEG_QUALITY = 90
private const val PNG_QUALITY = 100

/** Picture formats a comic's page is kept in without losing anything. */
private val LOSSLESS = setOf("png", "gif", "bmp")

private val JPEG = setOf("jpg", "jpeg")

/** Turned [quarters] quarter turns clockwise. */
internal fun Picture.turned(quarters: Int): Picture =
    if (Math.floorMod(quarters, QUARTERS) == 0) this else map { it.turned(quarters) }
