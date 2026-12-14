package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.books.ComicArchive
import io.github.frankgrobbelaar.kendai.books.ComicArchives
import io.github.frankgrobbelaar.kendai.books.isComicExtra
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext

/**
 * A comic in a RAR, 7z or tar archive written as a CBZ: each page's picture copied as it is, in the
 * order kendai shows them, and named by its number, then each other file it holds copied as it is,
 * at its own path, such as its ComicInfo.xml, but for a Mac's leftovers ([isComicExtra]). The CBZ's
 * pages are the comic's, one for one, so its place, bookmarks and pages' layout carry over as they
 * are.
 */
internal object ComicConverter {
    /** Writes [source] as a CBZ to [to], telling [report] how far it got. */
    suspend fun write(source: File, to: File, report: (Float) -> Unit) {
        // What's read on the way to a page in a RAR, 7z or tar is kept beside the CBZ meanwhile.
        // A run the app's closing or a power cut stopped may have left half a page there.
        val cache = File(to.path + CACHE)
        cache.deleteRecursively()
        try {
            val job = currentCoroutineContext()[Job]
            val comic = ComicArchives.open(source, cache) { job?.isActive != false }
            try {
                copy(comic, to, report)
            } finally {
                comic.close()
            }
        } finally {
            cache.deleteRecursively()
        }
    }

    private suspend fun copy(comic: ComicArchive, to: File, report: (Float) -> Unit) {
        val pages = comic.pictures
        if (pages.isEmpty()) throw ConvertException(ConvertFailure.Damaged)
        CbzWriter(to, most = pages.size).use { cbz ->
            for ((index, page) in pages.withIndex()) {
                val bytes = comic.bytes(index) ?: throw IOException("The comic was closed")
                cbz.add(bytes, page.substringAfterLast('.').lowercase())
                report((index + 1f) / pages.size)
            }
            comic.eachExtra(cbz::extra)
        }
    }

    private const val CACHE = ".pages"
}
