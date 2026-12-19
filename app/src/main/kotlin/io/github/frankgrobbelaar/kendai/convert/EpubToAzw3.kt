package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.BookDetails
import java.io.File
import java.io.IOException

/**
 * Converts an EPUB into an AZW3 book, KF8 alone, as Kindles since 2012 read it: the book's own
 * pages, styles, fonts and pictures, its links and its cover ([Kf8Markup]), with its contents
 * indexed for the Kindle's Go to menu ([ContentsIndex]), written record by record ([MobiWriter]). A
 * book locked with DRM says so.
 */
internal object EpubToAzw3 {
    /**
     * Writes [source] as an AZW3 to [to], telling [progress] how far it got, from 0 to 1. The
     * pictures and fonts wait in a file beside [to] until they're written, which goes after.
     */
    fun write(source: File, to: File, progress: (Float) -> Unit) {
        val spool = EpubToMobi.spoolFor(to)
        try {
            EpubSource.open(source, BookDetails.titleFromName(source.name)).use { epub ->
                RecordSpool(spool).use { resources -> write(epub, resources, to, progress) }
            }
        } finally {
            spool.delete()
        }
    }

    private fun write(
        epub: EpubSource,
        spool: RecordSpool,
        to: File,
        progress: (Float) -> Unit,
    ) {
        val resources = MobiImages(epub, spool, MobiPictures::fitForKf8)
        resources.addCover()
        val book = Kf8Markup(epub, resources) { progress(it * MARKUP) }.write()
        if (book.text.isEmpty()) throw IOException("A book with no pages to write")
        progress(MARKUP)
        val lines =
            book.contents.mapNotNull { line ->
                book.placeOf(line.target)?.let {
                    ContentsIndex.Line(line.title, line.depth, it.position, it.fragment, it.offset)
                }
            }
        val end = book.flowEnds.first()
        val contents =
            if (lines.isEmpty()) emptyList() else ContentsIndex.records(lines, end, kf8 = true)
        val parts =
            MobiWriter.Kf8Parts(book.flowEnds, book.fragmentRecords(), book.skeletonRecords())
        MobiWriter.write(book.text, contents, resources, epub.details, to, parts) {
            progress(MARKUP + (1 - MARKUP) * it)
        }
    }

    /** How much of the work turning the chapters into the book's text is; writing is the rest. */
    private const val MARKUP = 0.5f
}
