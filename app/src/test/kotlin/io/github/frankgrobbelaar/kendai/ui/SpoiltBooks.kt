package io.github.frankgrobbelaar.kendai.ui

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Where a sample EPUB keeps its first chapter, its second and its third. */
internal const val FIRST_CHAPTER = "OEBPS/text.xhtml"
internal const val SECOND_CHAPTER = "OEBPS/text2.xhtml"
internal const val THIRD_CHAPTER = "OEBPS/text3.xhtml"

/** [epub] with its first chapter's bytes spoilt where they're kept, so it can't be read. */
internal fun spoilt(epub: File, chapter: String = FIRST_CHAPTER): File {
    val bytes = epub.readBytes()
    val name = chapter.toByteArray()
    // The chapter's local header: its signature, 26 bytes about it, its name, a field of
    // extras, then its deflated bytes.
    val header =
        (0..bytes.size - LOCAL_HEADER - name.size).first { at ->
            bytes.copyOfRange(at, at + LOCAL_SIGNATURE.size).contentEquals(LOCAL_SIGNATURE) &&
                bytes
                    .copyOfRange(at + LOCAL_HEADER, at + LOCAL_HEADER + name.size)
                    .contentEquals(name)
        }
    val extras =
        (bytes[header + EXTRAS_LENGTH].toInt() and BYTE) or
            ((bytes[header + EXTRAS_LENGTH + 1].toInt() and BYTE) shl Byte.SIZE_BITS)
    val data = header + LOCAL_HEADER + name.size + extras
    // A first block of a kind deflated data doesn't have.
    bytes.fill(BYTE.toByte(), data, data + LOCAL_SIGNATURE.size)
    epub.writeBytes(bytes)
    return epub
}

/** [epub] without its first chapter, which its contents still list. */
internal fun withoutFirstChapter(epub: File): File {
    val kept =
        ZipFile(epub).use { zip ->
            zip.entries()
                .toList()
                .filter { it.name != FIRST_CHAPTER }
                .map { it.name to zip.getInputStream(it).readBytes() }
        }
    ZipOutputStream(epub.outputStream()).use { zip ->
        for ((name, bytes) in kept) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(bytes)
            zip.closeEntry()
        }
    }
    return epub
}

/**
 * A ZIP file's local header: how it starts, how long it is, and where it says how long its extras
 * are.
 */
private val LOCAL_SIGNATURE = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
private const val LOCAL_HEADER = 30
private const val EXTRAS_LENGTH = 28
private const val BYTE = 0xFF
