package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.BookFormat
import java.io.File
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Books the reader opens as EPUBs converted from formats Readium doesn't read, such as FB2, and
 * guides read as books. Each is kept in the cache by its fingerprint, so it opens at once the next
 * time; only the few read last are kept. A place in one points into the EPUB the converters make,
 * which is the same each time.
 */
class ConvertedBooks(
    private val folder: File,
    private val converter: Converter,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val converting = Mutex()

    /** Whether books in [format] open as EPUBs converted from them: not PDFs, read as pages. */
    fun converts(format: BookFormat): Boolean =
        format != BookFormat.Pdf && BookFormat.Epub in converter.targetsOf(format)

    /**
     * [file], with that [fingerprint], as an EPUB: the one kept, or one converted now, telling
     * [progress] how far the conversion has got, from 0 to 1. Throws a ConvertException saying why
     * it can't be.
     */
    suspend fun epubOf(file: File, fingerprint: String, progress: (Float) -> Unit = {}): File =
        kept(fingerprint) { to ->
            converter.convert(file, BookFormat.Epub, to, progress = progress)
        }

    /**
     * The guide [guide], with that [fingerprint], as a book, its words read from [text] in
     * [charset] ([Converter.readAsBook]), kept as [epubOf] keeps a book: a guide is never converted
     * into an EPUB otherwise.
     */
    suspend fun bookOf(
        guide: File,
        text: File,
        charset: Charset,
        fingerprint: String,
        progress: (Float) -> Unit = {},
    ): File = kept(fingerprint) { to -> converter.readAsBook(guide, text, charset, to, progress) }

    /**
     * The guide with [fingerprint] as a book, if one's kept from before ([bookOf]), so it opens
     * without the guide being read again: null if there's none.
     */
    suspend fun keptBookOf(fingerprint: String): File? =
        withContext(io) { converting.withLock { keptEpub(fingerprint) } }

    /** The EPUB kept for [fingerprint], or else the one [convert] writes now. */
    private suspend fun kept(fingerprint: String, convert: suspend (to: File) -> Unit): File =
        withContext(io) {
            converting.withLock {
                keptEpub(fingerprint)?.let {
                    return@withLock it
                }
                val epub = epubFor(fingerprint)
                folder.mkdirs()
                val part = File(folder, "$fingerprint.part")
                try {
                    convert(part)
                    Files.move(part.toPath(), epub.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    epub.setLastModified(clock())
                } finally {
                    part.delete()
                }
                forgetOld()
                epub
            }
        }

    /** The EPUB kept for [fingerprint], now the one read last, if there's one. */
    private fun keptEpub(fingerprint: String): File? =
        epubFor(fingerprint).takeIf { it.isFile }?.also { it.setLastModified(clock()) }

    private fun epubFor(fingerprint: String) = File(folder, "$fingerprint-$VERSION.epub")

    /** Keeps only the books read last, and nothing of a conversion kendai was stopped in. */
    private fun forgetOld() {
        val files = folder.listFiles().orEmpty()
        files.filter { it.name.endsWith(".part") }.forEach { it.delete() }
        files
            .filter { it.name.endsWith(".epub") }
            .sortedByDescending { it.lastModified() }
            .drop(KEPT)
            .forEach { it.delete() }
    }

    private companion object {
        /**
         * Raised when the converters write books differently, so ones kept from before are
         * converted again.
         */
        const val VERSION = 7
        const val KEPT = 5
    }
}
