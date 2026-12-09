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
     * [bytes] as text: in the encoding a byte order mark says, else in the one the text itself
     * [declared], else in UTF-8 if they're UTF-8, or nearly all are, else in Windows-1252, which
     * older text files written on Windows are in.
     */
    fun textOf(bytes: ByteArray, declared: Charset? = null): String {
        val marked = MARKS.firstOrNull { (mark, _) -> bytes.startsWith(mark) }
        return when {
            marked != null -> {
                val (mark, charset) = marked
                String(bytes, mark.size, bytes.size - mark.size, charset)
            }
            declared != null -> String(bytes, declared)
            else -> validUtf8Of(bytes) ?: nearlyUtf8Of(bytes) ?: String(bytes, WINDOWS_1252)
        }
    }

    /**
     * An HTML page's [bytes] as text, in the encoding a byte order mark, a `<meta>` tag or an XML
     * declaration in its first few kilobytes says, or else as [textOf] reads text that doesn't say.
     */
    fun htmlTextOf(bytes: ByteArray): String {
        val head = String(bytes, 0, minOf(bytes.size, HEAD_BYTES), Charsets.ISO_8859_1)
        val declared = DECLARED.find(head)?.groupValues?.get(1)?.let(::charsetOf)
        return textOf(bytes, declared)
    }

    /** [bytes] as UTF-8, or null if they aren't. */
    private fun validUtf8Of(bytes: ByteArray): String? =
        try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            null
        }

    /**
     * [bytes] as UTF-8 if four in five or more of their characters past ASCII are, or else null.
     * One stray byte in a UTF-8 file, as an old editor can leave, then shows as a replacement
     * character rather than garbling every accent, while Windows-1252's accents, single bytes UTF-8
     * can't read, are left to it.
     */
    private fun nearlyUtf8Of(bytes: ByteArray): String? {
        val text = String(bytes, Charsets.UTF_8)
        val stray = text.count { it == REPLACEMENT }
        val read = text.count { it > LAST_ASCII } - stray
        return text.takeIf { read >= stray * NEARLY_ALL }
    }

    /**
     * The encoding called [name], as browsers take it: Latin-1 and ASCII as Windows-1252, which
     * holds them both, and UTF-16 as UTF-8, as a page that says so in words ASCII can read isn't
     * UTF-16. Null if there's no such encoding.
     */
    private fun charsetOf(name: String): Charset? {
        val charset =
            try {
                Charset.forName(name)
            } catch (_: IllegalArgumentException) {
                null
            }
        return when (charset) {
            Charsets.ISO_8859_1,
            Charsets.US_ASCII -> WINDOWS_1252
            Charsets.UTF_16,
            Charsets.UTF_16BE,
            Charsets.UTF_16LE -> Charsets.UTF_8
            else -> charset
        }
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
    private const val REPLACEMENT = '\uFFFD'
    private const val LAST_ASCII = '\u007F'

    /** How many characters past ASCII read as UTF-8 make up for each byte that doesn't. */
    private const val NEARLY_ALL = 4

    /** Where an HTML page says what encoding it's in: a `<meta>` tag, or an XML declaration. */
    private val DECLARED =
        Regex(
            """(?:<meta\s[^>]*?charset|<\?xml\s[^>]*?encoding)\s*=\s*["']?\s*([\w.:-]+)""",
            RegexOption.IGNORE_CASE,
        )
    private const val HEAD_BYTES = 16 * 1024
    private const val EXCERPT_LINES = 12
    private const val EXCERPT_WIDTH = 28
    private val TITLE =
        Regex(
            "<title[^>]*>(.*?)</title>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
}
