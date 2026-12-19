package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.BookDetails
import java.io.File

/**
 * Converts an EPUB into a MOBI 6 book, the older Kindle format, for a Kindle to read from its
 * storage. The chapters are flattened into one page of Mobipocket's HTML ([MobiMarkup]), the links
 * given their places ([MobiOffsets]), and the file is written record by record ([MobiWriter]). A
 * book locked with DRM says so.
 *
 * Left out: the book's styles, beyond what its tags say, and the index of the contents (the NCX)
 * that newer Kindles use; the contents page it writes does the same job.
 */
internal object EpubToMobi {
    /** Writes [source] as a MOBI to [to], telling [progress] how far it got, from 0 to 1. */
    fun write(source: File, to: File, progress: (Float) -> Unit) {
        EpubSource.open(source, BookDetails.titleFromName(source.name)).use { epub ->
            val images = MobiImages(epub)
            images.addCover()
            val markup = MobiMarkup(epub, images) { progress(it * MARKUP) }
            val marked = markup.write()
            progress(MARKUP)
            val text = MobiOffsets.resolve(marked, markup.links) { progress(MARKUP) }
            MobiWriter.write(text, images, epub.details, to) {
                progress(RESOLVED + (1 - RESOLVED) * it)
            }
        }
    }

    /** How much of the work turning the chapters into the book's text is; writing is the rest. */
    private const val MARKUP = 0.5f
    private const val RESOLVED = 0.55f
}
