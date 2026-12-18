package io.github.frankgrobbelaar.kendai.library

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CharsetDecoder
import java.nio.charset.CodingErrorAction
import java.nio.charset.IllegalCharsetNameException
import java.nio.charset.UnsupportedCharsetException

/**
 * XML's [bytes] as text, in the encoding their byte order mark or declaration says, or UTF-8 if
 * neither does. Fails if they aren't text in that encoding, rather than change any of it.
 */
internal fun xmlTextOf(bytes: ByteArray): String {
    val (charset, mark) = xmlCharsetOf(bytes)
    return strictDecoder(charset).decode(ByteBuffer.wrap(bytes, mark, bytes.size - mark)).toString()
}

/**
 * XML's [bytes] as text, as [xmlTextOf] reads them; or, if they aren't text in the encoding they
 * say, or it's one Android doesn't know, in UTF-8, as most are, if they're text in that; or else as
 * Windows writes Western letters, a byte each, as a tool that didn't say, or said wrongly, most
 * likely wrote them, which reads any bytes.
 */
internal fun xmlTextOrWindows(bytes: ByteArray): String =
    try {
        xmlTextOf(bytes)
    } catch (_: IOException) {
        utf8OrNull(bytes) ?: bytes.toString(WINDOWS_LATIN)
    }

/** [bytes] as text in UTF-8, or null if they aren't text in it. */
private fun utf8OrNull(bytes: ByteArray): String? =
    try {
        strictDecoder(Charsets.UTF_8).decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        null
    }

/** How Windows writes Western letters, a byte each. */
private val WINDOWS_LATIN = Charset.forName("windows-1252")

/**
 * The encoding XML whose first bytes are [head] is in, and how many bytes its byte order mark
 * takes: as its mark says, or else its declaration; UTF-8 if neither does, as XML has it.
 */
internal fun xmlCharsetOf(head: ByteArray): Pair<Charset, Int> {
    fun starts(vararg bytes: Int) =
        head.size >= bytes.size && bytes.indices.all { head[it] == bytes[it].toByte() }
    return MARKS.entries
        .firstOrNull { starts(*it.key) }
        ?.let { (mark, charset) ->
            // A mark that's "<?" in UTF-16 isn't one, but the declaration's start.
            charset to if (mark[0] == LESS_THAN || mark[1] == LESS_THAN) 0 else mark.size
        } ?: (declaredCharset(String(head, Charsets.ISO_8859_1)) to 0)
}

/** How XML starts in encodings that say so in its first bytes, and what each says. */
private val MARKS =
    mapOf(
        intArrayOf(0xEF, 0xBB, 0xBF) to Charsets.UTF_8,
        intArrayOf(0xFE, 0xFF) to Charsets.UTF_16BE,
        intArrayOf(0xFF, 0xFE) to Charsets.UTF_16LE,
        // "<?", with no mark, in UTF-16.
        intArrayOf(0x00, 0x3C, 0x00, 0x3F) to Charsets.UTF_16BE,
        intArrayOf(0x3C, 0x00, 0x3F, 0x00) to Charsets.UTF_16LE,
    )

private const val LESS_THAN = 0x3C

/**
 * The encoding [head]'s XML declaration names, UTF-8 if it names none. One that says UTF-16 but is
 * written in single bytes, as its declaration being read here shows, is UTF-8.
 */
private fun declaredCharset(head: String): Charset {
    val declaration = DECLARATION.find(head.trimStart()) ?: return Charsets.UTF_8
    val name =
        ENCODING.find(declaration.value)?.groupValues?.get(2)?.trim() ?: return Charsets.UTF_8
    if (
        name.startsWith("UTF-16", ignoreCase = true) || name.startsWith("UTF-32", ignoreCase = true)
    ) {
        return Charsets.UTF_8
    }
    return try {
        Charset.forName(name)
    } catch (e: IllegalCharsetNameException) {
        throw IOException("XML in an encoding Android doesn't know: $name", e)
    } catch (e: UnsupportedCharsetException) {
        throw IOException("XML in an encoding Android doesn't know: $name", e)
    }
}

/** A decoder for [charset] that fails on bytes that aren't text in it, rather than change them. */
internal fun strictDecoder(charset: Charset): CharsetDecoder =
    charset
        .newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)

/**
 * [declaration], an XML declaration, saying the document is in UTF-8, as it's written now; one that
 * names no encoding says so already.
 */
internal fun inUtf8(declaration: String): String =
    ENCODING.replace(declaration) { match ->
        "encoding=${match.groupValues[1]}UTF-8${match.groupValues[1]}"
    }

/**
 * [text], an XML document, saying it's in UTF-8 in its declaration, if it has one: found after any
 * white space before it, as its encoding is.
 */
internal fun declaredUtf8(text: String): String {
    val start = text.length - text.trimStart().length
    val declaration = DECLARATION.find(text.substring(start)) ?: return text
    return text.substring(0, start) +
        inUtf8(declaration.value) +
        text.substring(start + declaration.range.last + 1)
}

private val DECLARATION = Regex("""^<\?xml\s[^>]*\?>""")
private val ENCODING = Regex("""encoding\s*=\s*(["'])(.*?)\1""")
