package io.github.frankgrobbelaar.kendai.library

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** What plain text, Markdown and HTML say about themselves, from their first few kilobytes. */
internal object PlainText {
    /** A guide's first lines, as its cover shows them: a dozen, cut to the cover's width. */
    fun excerptOf(file: File): String =
        headOf(file)
            .lineSequence()
            .map { it.trimEnd() }
            .filter { it.isNotBlank() }
            .take(EXCERPT_LINES)
            .joinToString("\n") { it.take(EXCERPT_WIDTH) }

    /** A Markdown document's first top-level heading. */
    fun markdownTitle(file: File): String? =
        headOf(file).lineSequence().firstOrNull { it.startsWith("# ") }?.removePrefix("# ")?.trim()

    /** An HTML page's title. */
    fun htmlTitle(file: File): String? =
        TITLE.find(headOf(file))
            ?.groupValues
            ?.get(1)
            ?.replace("&amp;", "&")
            ?.replace("&lt;", "<")
            ?.replace("&gt;", ">")
            ?.replace("&quot;", "\"")
            ?.replace("&#39;", "'")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    /**
     * [bytes] as text: in the encoding a byte order mark says, else in UTF-8 if they're UTF-8, else
     * in Windows-1252, which older text files written on Windows are in.
     */
    fun textOf(bytes: ByteArray): String {
        val (mark, charset) =
            MARKS.firstOrNull { (mark, _) -> bytes.startsWith(mark) }
                ?: return utf8Of(bytes) ?: String(bytes, WINDOWS_1252)
        return String(bytes, mark.size, bytes.size - mark.size, charset)
    }

    /** [bytes] as UTF-8, or null if they aren't. */
    private fun utf8Of(bytes: ByteArray): String? =
        try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            null
        }

    private fun ByteArray.startsWith(mark: ByteArray): Boolean =
        size >= mark.size && mark.indices.all { this[it] == mark[it] }

    private fun headOf(file: File): String =
        file.inputStream().use { it.readUpTo(HEAD_BYTES) }.toString(Charsets.UTF_8)

    /** The byte order marks text can start with, and the encodings they say. */
    private val MARKS =
        listOf(
            byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) to Charsets.UTF_8,
            byteArrayOf(0xFF.toByte(), 0xFE.toByte()) to Charsets.UTF_16LE,
            byteArrayOf(0xFE.toByte(), 0xFF.toByte()) to Charsets.UTF_16BE,
        )
    private val WINDOWS_1252 = Charset.forName("windows-1252")
    private const val HEAD_BYTES = 16 * 1024
    private const val EXCERPT_LINES = 12
    private const val EXCERPT_WIDTH = 28
    private val TITLE =
        Regex(
            "<title[^>]*>(.*?)</title>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
}
