package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.files.FileSource
import io.github.frankgrobbelaar.kendai.files.Source
import io.github.frankgrobbelaar.kendai.files.bytesAt
import java.io.File

/**
 * What a PDF's or a comic's file really is, from its first bytes: comics are often named for the
 * wrong archive, a CBR that's a ZIP being the usual one.
 */
internal enum class Container {
    Pdf,
    Zip,
    Rar,
    SevenZip,
    Tar;

    companion object {
        /** What [file] is, or null if it's none of these. */
        fun of(file: File): Container? = FileSource(file).use(::of)

        /** What the file [source] reads is, or null if it's none of these. */
        fun of(source: Source): Container? {
            val head = source.bytesAt(0, HEAD)
            return when {
                head.startsWith(ZIP) -> Zip
                head.startsWith(RAR) -> Rar
                head.startsWith(SEVEN_ZIP) -> SevenZip
                head.startsWith(TAR, at = TAR_AT) -> Tar
                // A PDF may have a little before its header, as long as it's near the start.
                head.indexOf(PDF) >= 0 -> Pdf
                else -> null
            }
        }

        private fun ByteArray.startsWith(magic: ByteArray, at: Int = 0): Boolean =
            size >= at + magic.size && magic.indices.all { this[at + it] == magic[it] }

        private fun ByteArray.indexOf(magic: ByteArray): Int =
            (0..size - magic.size).firstOrNull { startsWith(magic, at = it) } ?: -1

        private const val HEAD = 1024
        private val ZIP = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
        private val RAR = "Rar!".toByteArray()
        private val SEVEN_ZIP = byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C)
        private val TAR = "ustar".toByteArray()
        private const val TAR_AT = 257
        private val PDF = "%PDF-".toByteArray()
    }
}
