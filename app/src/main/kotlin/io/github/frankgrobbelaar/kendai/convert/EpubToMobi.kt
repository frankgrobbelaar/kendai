package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.BookDetails
import java.io.File

/**
 * Converts an EPUB into a MOBI 6 book, the older Kindle format, for a Kindle to read from its
 * storage. The chapters are flattened into one page of Mobipocket's HTML ([MobiMarkup]), the links
 * given their places ([MobiOffsets]), the contents indexed for the Kindle's Go to menu
 * ([ContentsIndex]), and the file is written record by record ([MobiWriter]). A book locked with
 * DRM says so.
 *
 * Left out: the book's styles, beyond what its tags say.
 */
internal object EpubToMobi {
    /**
     * Writes [source] as a MOBI to [to], telling [progress] how far it got, from 0 to 1. The
     * pictures wait in a file beside [to] until they're written ([spoolFor]), which goes after.
     */
    fun write(source: File, to: File, progress: (Float) -> Unit) {
        val spool = spoolFor(to)
        try {
            EpubSource.open(source, BookDetails.titleFromName(source.name)).use { epub ->
                RecordSpool(spool).use { pictures -> write(epub, pictures, to, progress) }
            }
        } finally {
            spool.delete()
        }
    }

    private fun write(
        epub: EpubSource,
        pictures: RecordSpool,
        to: File,
        progress: (Float) -> Unit,
    ) {
        val images = MobiImages(epub, pictures)
        images.addCover()
        val markup = MobiMarkup(epub, images) { progress(it * MARKUP) }
        val marked = markup.write()
        progress(MARKUP)
        val text = MobiOffsets.resolve(marked, markup.links) { progress(MARKUP) }
        val lines =
            markup.contents.map { (entry, link) ->
                ContentsIndex.Line(entry.title, entry.depth, text.placeOf(link))
            }
        val end = text.bytes.size - MOBI_END.length
        val contents = if (lines.isEmpty()) emptyList() else ContentsIndex.records(lines, end)
        MobiWriter.write(text.bytes, contents, images, epub.details, to) {
            progress(RESOLVED + (1 - RESOLVED) * it)
        }
    }

    /** The file the pictures of a book written to [to] wait in, in the same folder. */
    fun spoolFor(to: File): File = File(to.absoluteFile.parentFile, "${to.name}.pictures")

    /** How much of the work turning the chapters into the book's text is; writing is the rest. */
    private const val MARKUP = 0.5f
    private const val RESOLVED = 0.55f
}
