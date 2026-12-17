package io.github.frankgrobbelaar.kendai.cleanup

import io.github.frankgrobbelaar.kendai.files.FileSource
import io.github.frankgrobbelaar.kendai.library.MAX_ENTRY_BYTES
import io.github.frankgrobbelaar.kendai.library.SourceChannel
import io.github.frankgrobbelaar.kendai.library.readUpTo
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.Charset
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.ZipEntry
import org.readium.r2.shared.util.zip.compress.archivers.zip.ZipArchiveEntry
import org.readium.r2.shared.util.zip.compress.archivers.zip.ZipArchiveOutputStream
import org.readium.r2.shared.util.zip.compress.archivers.zip.ZipFile

/**
 * A ZIP, an EPUB or a CBZ, to be written again with a few of its files changed. Its other files are
 * copied as they're stored, byte for byte, compressed or not, with Apache Commons Compress, which
 * Readium carries its own copy of and kendai already reads ZIPs on servers with, as Android's own
 * ZIP classes can only copy a file by unpacking it and packing it again. Their names are written as
 * they're stored too, whatever they're in ([zipIn]).
 */
internal class ZipRewrite(file: File) : Closeable {
    private val source = FileSource(file)
    private val zip =
        try {
            zipIn(source, file.name)
        } catch (e: IOException) {
            source.close()
            throw e
        }

    /** What its names are read in, and so written in. */
    private val encoding = Charset.forName(zip.encoding)

    /** Its files and folders, in the order they're stored. */
    val entries: List<ZipArchiveEntry> = zip.entriesInPhysicalOrder.toList()

    /** The names of its files, without its folders. */
    val names: List<String> = entries.filterNot { it.isDirectory }.map { it.name }

    /** The file called [name], unpacked, or null if there's none; one too big to read fails. */
    fun bytesOf(name: String): ByteArray? {
        val entry = zip.getEntry(name) ?: return null
        val bytes = zip.getInputStream(entry).use { it.readUpTo(MAX_ENTRY_BYTES + 1, entry.size) }
        if (bytes.size > MAX_ENTRY_BYTES) throw IOException("$name is too big to read")
        return bytes
    }

    /**
     * Writes it to [to]: each file and folder as it's stored, but for those [changed], which get
     * their new bytes where they were, or go after the rest if they're new. An EPUB's [mimetype],
     * if it's given, goes first and stored, as its specification asks. Tells [progress] how far
     * it's got.
     */
    fun writeTo(
        to: File,
        changed: List<NewEntry> = emptyList(),
        mimetype: ByteArray? = null,
        progress: (Float) -> Unit = {},
    ) {
        entries.forEach(::checkCopyable)
        val byName = changed.associateBy { it.name }
        ZipArchiveOutputStream(BufferedOutputStream(FileOutputStream(to))).use { out ->
            // The names go in as they were read: in UTF-8, saying so, or a byte a character.
            out.setEncoding(encoding.name())
            if (mimetype != null) out.add(NewEntry(MIMETYPE, mimetype, deflated = false))
            entries.forEachIndexed { index, entry ->
                val new = byName[entry.name]
                when {
                    mimetype != null && entry.name == MIMETYPE -> Unit
                    new != null -> out.add(new, entry.time)
                    else -> zip.getRawInputStream(entry).use { out.addRawArchiveEntry(entry, it) }
                }
                progress((index + 1f) / (entries.size + 1))
            }
            val stored = entries.map { it.name }.toSet()
            changed.filter { it.name !in stored }.forEach { out.add(it) }
        }
        progress(1f)
    }

    override fun close() {
        try {
            zip.close()
        } finally {
            source.close()
        }
    }

    /**
     * Fails for an [entry] that can't be copied as it's stored: one encrypted, as the ZIP would no
     * longer say it is, or one whose name wouldn't be written as it's stored, as one that isn't in
     * UTF-8 where others say they are.
     */
    private fun checkCopyable(entry: ZipArchiveEntry) {
        if (entry.generalPurposeBit.usesEncryption()) {
            throw IOException("${entry.name} is encrypted")
        }
        if (!nameReadRight(entry, encoding)) throw IOException("A name in the ZIP isn't in UTF-8")
    }

    companion object {
        const val MIMETYPE = "mimetype"
    }
}

/**
 * The ZIP in [source], called [name], its names read in UTF-8, as most are. Where one isn't, and
 * none says it is, an older tool wrote them, Windows' own among them, in its computer's code page,
 * which a ZIP doesn't say: so they're read a byte a character (ISO 8859-1), to be written again as
 * they're stored, for other apps to read as they did.
 */
private fun zipIn(source: FileSource, name: String): ZipFile {
    val utf8 = ZipFile(SourceChannel(source), name, Charsets.UTF_8.name(), true, true)
    val entries = utf8.entriesInPhysicalOrder.toList()
    val asStored =
        entries.none { it.generalPurposeBit.usesUTF8ForNames() } &&
            entries.any { !nameReadRight(it, Charsets.UTF_8) }
    if (!asStored) return utf8
    utf8.close()
    return ZipFile(SourceChannel(source), name, Charsets.ISO_8859_1.name(), false, true)
}

/**
 * Whether [entry]'s name, read in [encoding], is its stored bytes, so it's written again as it was.
 * One the ZIP says is in UTF-8, or gives in Unicode too, in Info-ZIP's field for that, is read as
 * it says, so it is.
 */
private fun nameReadRight(entry: ZipArchiveEntry, encoding: Charset): Boolean =
    entry.nameSource != ZipArchiveEntry.NameSource.NAME ||
        entry.rawName?.contentEquals(entry.name.toByteArray(encoding)) != false

/**
 * A file to write into a ZIP: [bytes] called [name], [deflated], or stored, as pictures are best,
 * since they come compressed already.
 */
internal class NewEntry(val name: String, val bytes: ByteArray, val deflated: Boolean = true)

/** Adds [new], dated [time] if it's known. */
private fun ZipArchiveOutputStream.add(new: NewEntry, time: Long = -1) {
    val bytes = new.bytes
    val stored = if (new.deflated) deflate(bytes) else bytes
    val entry =
        ZipArchiveEntry(new.name).apply {
            method = if (new.deflated) ZipEntry.DEFLATED else ZipEntry.STORED
            size = bytes.size.toLong()
            compressedSize = stored.size.toLong()
            crc = CRC32().apply { update(bytes) }.value
            if (time >= 0) this.time = time
        }
    addRawArchiveEntry(entry, ByteArrayInputStream(stored))
}

/** [bytes] deflated, as a ZIP stores them, without zlib's header. */
private fun deflate(bytes: ByteArray): ByteArray {
    val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
    try {
        val out = ByteArrayOutputStream()
        DeflaterOutputStream(out, deflater).use { it.write(bytes) }
        return out.toByteArray()
    } finally {
        deflater.end()
    }
}
