package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.BookDetails
import io.github.frankgrobbelaar.kendai.library.KindleFile
import java.io.File

/**
 * Converts Kindle books, MOBI, AZW and AZW3, into EPUB: from the newer KF8 part when the file has
 * one, as it keeps the book's own styles and layout, else from the older MOBI part. A book locked
 * with DRM says so.
 */
internal object KindleConverter {
    /** Writes [source] as an EPUB to [to], telling [progress] how far it got, from 0 to 1. */
    fun write(source: File, to: File, progress: (Float) -> Unit) {
        if (KindleFile.isLockedKfx(source)) throw ConvertException(ConvertFailure.Locked)
        KindleFile.open(source).use { kindle ->
            val kf8 = kindle.kf8
            val part = kf8 ?: kindle.first
            if (part.encryption != 0) throw ConvertException(ConvertFailure.Locked)
            val title = BookDetails.titleFromName(source.name)
            val reading = { done: Float -> progress(done * READING) }
            val book =
                if (kf8 != null) Kf8Converter(kindle, kf8, title).read(reading)
                else MobiConverter(kindle, part, title).read(reading)
            EpubPacker.pack(book, to) { progress(READING + (1 - READING) * it) }
        }
    }

    /** How much of the work reading the book is; packing it, pictures and all, is the rest. */
    private const val READING = 0.5f
}
