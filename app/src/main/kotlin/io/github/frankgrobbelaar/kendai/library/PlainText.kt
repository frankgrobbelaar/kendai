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

    /**
     * A Markdown document's title: the one its front matter gives, or its first top-level heading.
     */
    fun markdownTitle(file: File): String? {
        val markdown = markdownOf(headOf(file))
        return markdown.title
            ?: markdown.body
                .lineSequence()
                .firstOrNull { it.startsWith("# ") }
                ?.removePrefix("# ")
                ?.trim()
    }

    /**
     * The Markdown document [text] apart from the front matter it may start with, as static site
     * generators and notes apps write it: YAML between `---` lines, the second of which can be
     * `...`, or TOML between `+++` lines. Front matter starts with a key, or ends at once, so a
     * document that starts with a rule keeps it. Its title is a `title` on a line of its own, plain
     * or quoted.
     */
    fun markdownOf(text: String): Markdown {
        val found = YAML.find(text) ?: TOML.find(text) ?: return Markdown(null, text)
        val title = TITLE_KEY.find(found.groupValues[1])?.groupValues?.get(1)?.let(::scalarOf)
        return Markdown(title, text.substring(found.range.last + 1))
    }

    /**
     * The words a front matter's [written] value says, if they're on its line: quoted as YAML or
     * TOML quote them, or plain, without a comment after them.
     */
    private fun scalarOf(written: String): String? {
        val value = written.trim()
        val quoted = QUOTED.find(value)
        val words =
            when {
                value.startsWith('"') -> quoted?.groupValues?.get(1)?.replace(ESCAPED, "$1")
                value.startsWith('\'') -> quoted?.groupValues?.get(2)?.replace("''", "'")
                // A block of lines, as YAML writes one, isn't a title on one line.
                value.startsWith('|') || value.startsWith('>') -> null
                else -> value.substringBefore(" #")
            }
        return words?.trim()?.takeIf { it.isNotEmpty() }
    }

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
     * The encoding [label] names, as browsers take it: as [LABELS] says for a label Java reads
     * otherwise, or doesn't know, under the first name for it this device has; Latin-1 and ASCII as
     * Windows-1252, which holds them both; and UTF-16 as UTF-8, as a page that says so in words
     * ASCII can read isn't UTF-16. Null if there's no such encoding.
     */
    private fun charsetOf(label: String): Charset? {
        val name = LABELS[label.lowercase()]?.firstOrNull(Charset::isSupported) ?: label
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

    /**
     * The labels a page can give its encoding that browsers read otherwise than Java does, or that
     * Java doesn't know, as the WHATWG's Encoding standard has them: each with the names Java and
     * Android know the encoding browsers mean by, the one to try first first.
     */
    private val LABELS: Map<String, List<String>> =
        listOf(
                "GB18030" to
                    "chinese csgb2312 csiso58gb231280 gb2312 gb_2312 gb_2312-80 gbk iso-ir-58 x-gbk",
                "windows-949 x-windows-949" to
                    "cseuckr csksc56011987 euc-kr iso-ir-149 korean ks_c_5601-1987 " +
                        "ks_c_5601-1989 ksc5601 ksc_5601",
                "windows-31j" to "csshiftjis ms_kanji shift-jis shift_jis sjis x-sjis",
                "Big5-HKSCS" to "big5 cn-big5 csbig5 x-x-big5",
                "windows-1254" to
                    "csisolatin5 iso-8859-9 iso-ir-148 iso8859-9 iso88599 iso_8859-9 " +
                        "iso_8859-9:1989 l5 latin5 x-cp1254",
                "windows-874 x-windows-874" to "dos-874 iso-8859-11 iso8859-11 iso885911 tis-620",
                "macintosh x-MacRoman" to "csmacintosh mac macintosh x-mac-roman",
                "x-mac-cyrillic x-MacCyrillic" to "x-mac-cyrillic x-mac-ukrainian",
                "KOI8-R" to "koi",
                "KOI8-U" to "koi8-ru",
                "ISO-8859-6" to "csiso88596e csiso88596i iso-8859-6-e iso-8859-6-i iso88596",
                "ISO-8859-8" to
                    "csiso88598e csiso88598i iso-8859-8-e iso-8859-8-i iso88598 logical visual",
                "ISO-8859-2" to "iso88592",
                "ISO-8859-3" to "iso88593",
                "ISO-8859-4" to "iso88594",
                "ISO-8859-5" to "iso88595",
                "ISO-8859-7" to "iso88597",
                "ISO-8859-13" to "iso885913",
                "ISO-8859-15" to "iso885915",
                "windows-1252" to "iso88591",
                "UTF-8" to "unicode11utf8 unicode20utf8 x-unicode20utf8",
            )
            .plus((0..8).map { "windows-125$it" to "x-cp125$it" })
            .flatMap { (names, labels) -> labels.split(' ').map { it to names.split(' ') } }
            .toMap()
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

    /** YAML front matter: a key on its first line, or nothing, then `---` or `...`. */
    private val YAML =
        Regex(
            """\A---[ \t]*(?:\r\n?|\n)(?:([\w"'-][^\r\n:]*:(?=[ \t\r\n]).*?)(?:\r\n?|\n))?""" +
                """(?:---|\.\.\.)[ \t]*(?:\r\n?|\n|\z)""",
            RegexOption.DOT_MATCHES_ALL,
        )

    /** TOML front matter: a key on its first line, or nothing, then `+++`. */
    private val TOML =
        Regex(
            """\A\+\+\+[ \t]*(?:\r\n?|\n)(?:([\w"'-][^\r\n=]*=.*?)(?:\r\n?|\n))?""" +
                """\+\+\+[ \t]*(?:\r\n?|\n|\z)""",
            RegexOption.DOT_MATCHES_ALL,
        )

    /** A front matter's title, on a line of its own, as YAML or TOML gives it. */
    private val TITLE_KEY =
        Regex("""^title[ \t]*[:=](.*)$""", setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE))

    /** Words in double quotes, with escapes, or in single quotes, with doubled ones. */
    private val QUOTED = Regex("""^"([^"\\]*+(?:\\.[^"\\]*+)*+)"|^'([^']*+(?:''[^']*+)*+)'""")
    private val ESCAPED = Regex("""\\(.)""")
    private const val EXCERPT_LINES = 12
    private const val EXCERPT_WIDTH = 28
    private val TITLE =
        Regex(
            "<title[^>]*>(.*?)</title>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
}

/** A Markdown document's [body], after any front matter, and the [title] that gives, if it does. */
internal class Markdown(val title: String?, val body: String)
