package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.files.Source
import io.github.frankgrobbelaar.kendai.files.bytesAt
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** What plain text, Markdown and HTML say about themselves, from their first few kilobytes. */
internal object PlainText {
    /** A guide's first lines, as its cover shows them: a dozen, cut to the cover's width. */
    fun excerptOf(source: Source): String =
        headOf(source)
            .lineSequence()
            .map { it.trimEnd() }
            .filter { it.isNotBlank() }
            .take(EXCERPT_LINES)
            .joinToString("\n") { it.take(EXCERPT_WIDTH) }

    /**
     * The Markdown document [text] apart from the front matter it may start with, as static site
     * generators and notes apps write it: YAML between `---` lines, the second of which can be
     * `...`, or TOML between `+++` lines. Front matter starts with a key, or ends at once, and each
     * of its lines reads as its language's ([FrontMatter]), so a document that starts with a rule
     * keeps it, and what follows. Its title is a `title` on a line of its own, plain or quoted.
     */
    fun markdownOf(text: String): Markdown {
        val found = FrontMatter.YAML.at(text) ?: FrontMatter.TOML.at(text)
        if (found == null) return Markdown(null, text)
        val (lines, end) = found
        val title = TITLE_KEY.find(lines)?.groupValues?.get(1)?.let(::scalarOf)
        return Markdown(title, text.substring(end))
    }

    /**
     * Whether [text], the start of a Markdown document, ends in the front matter it starts with
     * ([markdownOf]): each of its lines so far reads as front matter, and none has closed it yet,
     * so whether it's front matter at all depends on what follows.
     */
    fun opensFrontMatter(text: String): Boolean =
        FrontMatter.YAML.isOpenIn(text) || FrontMatter.TOML.isOpenIn(text)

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
     * [bytes] as UTF-8 if they're mostly UTF-8 ([isMostlyUtf8]), or else null. One stray byte in a
     * UTF-8 file, as an old editor can leave, then shows as a replacement character rather than
     * garbling every accent, while Windows-1252's accents, single bytes UTF-8 can't read, are left
     * to it.
     */
    private fun nearlyUtf8Of(bytes: ByteArray): String? {
        val text = String(bytes, Charsets.UTF_8)
        val stray = text.count { it == REPLACEMENT }
        val read = text.count { it > LAST_ASCII } - stray
        return text.takeIf { isMostlyUtf8(read, stray) }
    }

    /**
     * Whether text is UTF-8, from how many of its letters beyond ASCII UTF-8 [read], and how many
     * [stray] bytes it couldn't: it is while the letters outnumber the stray bytes four to one, as
     * in a guide or a document written in UTF-8 that a few bytes of something else got into, each
     * of which shows as a mark. Windows-1252's letters seldom read as UTF-8, so text in it has more
     * stray bytes than that. Text with nothing beyond ASCII is either.
     */
    fun isMostlyUtf8(read: Int, stray: Int): Boolean = read >= stray * NEARLY_ALL

    /**
     * The encoding [label] names, as browsers take it ([LABELS]), under the first name for it this
     * device has; null if it's none of the WHATWG's labels, or names an encoding no device has, so
     * the bytes say.
     */
    private fun charsetOf(label: String): Charset? =
        LABELS[label.lowercase()]?.firstOrNull(Charset::isSupported)?.let(Charset::forName)

    private fun ByteArray.startsWith(mark: ByteArray): Boolean =
        size >= mark.size && mark.indices.all { this[it] == mark[it] }

    private fun headOf(source: Source): String =
        source.bytesAt(0, HEAD_BYTES).toString(Charsets.UTF_8)

    /** The byte order marks text can start with, and the encodings they say. */
    private val MARKS =
        listOf(
            byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) to Charsets.UTF_8,
            byteArrayOf(0xFF.toByte(), 0xFE.toByte()) to Charsets.UTF_16LE,
            byteArrayOf(0xFE.toByte(), 0xFF.toByte()) to Charsets.UTF_16BE,
        )
    private val WINDOWS_1252 = Charset.forName("windows-1252")

    /**
     * The labels a page can give its encoding, as the WHATWG's Encoding standard has them, each
     * with the names Java and Android know the encoding browsers mean by, the one to try first
     * first: GBK as GB18030, which holds it; Shift_JIS as Windows-31J, EUC-KR as Windows-949 and
     * Big5 as Big5-HKSCS, which browsers read for them; Latin-1 and ASCII as Windows-1252, which
     * holds them both; and UTF-16 as UTF-8, as a page that says so in words ASCII can read isn't
     * UTF-16, and the user-defined one as Windows-1252, as browsers do. The replacement encoding's
     * labels are left out, as a page that names one is read as its bytes say.
     */
    private val LABELS: Map<String, List<String>> =
        listOf(
                "UTF-8" to
                    "unicode-1-1-utf-8 unicode11utf8 unicode20utf8 utf-8 utf8 x-unicode20utf8 " +
                        "unicodefffe utf-16be csunicode iso-10646-ucs-2 ucs-2 unicode " +
                        "unicodefeff utf-16 utf-16le",
                "IBM866 cp866" to "866 cp866 csibm866 ibm866",
                "ISO-8859-2" to
                    "csisolatin2 iso-8859-2 iso-ir-101 iso8859-2 iso88592 iso_8859-2 " +
                        "iso_8859-2:1987 l2 latin2",
                "ISO-8859-3" to
                    "csisolatin3 iso-8859-3 iso-ir-109 iso8859-3 iso88593 iso_8859-3 " +
                        "iso_8859-3:1988 l3 latin3",
                "ISO-8859-4" to
                    "csisolatin4 iso-8859-4 iso-ir-110 iso8859-4 iso88594 iso_8859-4 " +
                        "iso_8859-4:1988 l4 latin4",
                "ISO-8859-5" to
                    "csisolatincyrillic cyrillic iso-8859-5 iso-ir-144 iso8859-5 iso88595 " +
                        "iso_8859-5 iso_8859-5:1988",
                "ISO-8859-6" to
                    "arabic asmo-708 csiso88596e csiso88596i csisolatinarabic ecma-114 " +
                        "iso-8859-6 iso-8859-6-e iso-8859-6-i iso-ir-127 iso8859-6 iso88596 " +
                        "iso_8859-6 iso_8859-6:1987",
                "ISO-8859-7" to
                    "csisolatingreek ecma-118 elot_928 greek greek8 iso-8859-7 iso-ir-126 " +
                        "iso8859-7 iso88597 iso_8859-7 iso_8859-7:1987 sun_eu_greek",
                "ISO-8859-8" to
                    "csiso88598e csisolatinhebrew hebrew iso-8859-8 iso-8859-8-e iso-ir-138 " +
                        "iso8859-8 iso88598 iso_8859-8 iso_8859-8:1988 visual " +
                        "csiso88598i iso-8859-8-i logical",
                "ISO-8859-10" to
                    "csisolatin6 iso-8859-10 iso-ir-157 iso8859-10 iso885910 l6 latin6",
                "ISO-8859-13" to "iso-8859-13 iso8859-13 iso885913",
                "ISO-8859-14" to "iso-8859-14 iso8859-14 iso885914",
                "ISO-8859-15" to "csisolatin9 iso-8859-15 iso8859-15 iso885915 iso_8859-15 l9",
                "ISO-8859-16" to "iso-8859-16",
                "KOI8-R" to "cskoi8r koi koi8 koi8-r koi8_r",
                "KOI8-U" to "koi8-ru koi8-u",
                "macintosh x-MacRoman" to "csmacintosh mac macintosh x-mac-roman",
                "windows-874 x-windows-874" to
                    "dos-874 iso-8859-11 iso8859-11 iso885911 tis-620 windows-874",
                "windows-1250" to "cp1250 windows-1250 x-cp1250",
                "windows-1251" to "cp1251 windows-1251 x-cp1251",
                "windows-1252" to
                    "ansi_x3.4-1968 ascii cp1252 cp819 csisolatin1 ibm819 iso-8859-1 " +
                        "iso-ir-100 iso8859-1 iso88591 iso_8859-1 iso_8859-1:1987 l1 latin1 " +
                        "us-ascii windows-1252 x-cp1252 x-user-defined",
                "windows-1253" to "cp1253 windows-1253 x-cp1253",
                "windows-1254" to
                    "cp1254 csisolatin5 iso-8859-9 iso-ir-148 iso8859-9 iso88599 iso_8859-9 " +
                        "iso_8859-9:1989 l5 latin5 windows-1254 x-cp1254",
                "windows-1255" to "cp1255 windows-1255 x-cp1255",
                "windows-1256" to "cp1256 windows-1256 x-cp1256",
                "windows-1257" to "cp1257 windows-1257 x-cp1257",
                "windows-1258" to "cp1258 windows-1258 x-cp1258",
                "x-mac-cyrillic x-MacCyrillic" to "x-mac-cyrillic x-mac-ukrainian",
                "GB18030" to
                    "chinese csgb2312 csiso58gb231280 gb2312 gb_2312 gb_2312-80 gbk iso-ir-58 " +
                        "x-gbk gb18030",
                "Big5-HKSCS Big5" to "big5 big5-hkscs cn-big5 csbig5 x-x-big5",
                "EUC-JP" to "cseucpkdfmtjapanese euc-jp x-euc-jp",
                "ISO-2022-JP" to "csiso2022jp iso-2022-jp",
                "windows-31j Shift_JIS" to
                    "csshiftjis ms932 ms_kanji shift-jis shift_jis sjis windows-31j x-sjis",
                "windows-949 x-windows-949 EUC-KR" to
                    "cseuckr csksc56011987 euc-kr iso-ir-149 korean ks_c_5601-1987 " +
                        "ks_c_5601-1989 ksc5601 ksc_5601 windows-949",
            )
            .flatMap { (names, labels) -> labels.split(' ').map { it to names.split(' ') } }
            .toMap()
    private const val REPLACEMENT = '\uFFFD'
    private const val LAST_ASCII = '\u007F'

    /** How many letters read well there are, at the least, for each stray byte in UTF-8. */
    private const val NEARLY_ALL = 4

    /** Where an HTML page says what encoding it's in: a `<meta>` tag, or an XML declaration. */
    private val DECLARED =
        Regex(
            """(?:<meta\s[^>]*?charset|<\?xml\s[^>]*?encoding)\s*=\s*["']?\s*([\w.:-]+)""",
            RegexOption.IGNORE_CASE,
        )
    private const val HEAD_BYTES = 16 * 1024

    /** A front matter's title, on a line of its own, as YAML or TOML gives it. */
    private val TITLE_KEY =
        Regex("""^title[ \t]*[:=](.*)$""", setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE))

    /** Words in double quotes, with escapes, or in single quotes, with doubled ones. */
    private val QUOTED = Regex("""^"([^"\\]*+(?:\\.[^"\\]*+)*+)"|^'([^']*+(?:''[^']*+)*+)'""")
    private val ESCAPED = Regex("""\\(.)""")
    private const val EXCERPT_LINES = 12
    private const val EXCERPT_WIDTH = 28
}

/** A Markdown document's [body], after any front matter, and the [title] that gives, if it does. */
internal class Markdown(val title: String?, val body: String)

/**
 * A language of front matter, between a [fence] line and one of the lines that [close] it: its
 * [first] line a key, and each [other] line one of its own.
 */
private class FrontMatter(
    val fence: String,
    val close: Set<String>,
    val first: Regex,
    val other: Regex,
) {
    /**
     * The front matter of this language [text] starts with, as its lines, and where what follows it
     * starts; or null if it doesn't start with any. If the document [goesOn] past [text], front
     * matter still open at its end counts, to its end.
     */
    fun at(text: String, goesOn: Boolean = false): Pair<String, Int>? {
        val (opening, start) = lineAt(text, 0) ?: return null
        if (opening.trimEnd(' ', '\t') != fence) return null
        val lines = StringBuilder()
        var at = start
        while (true) {
            val (line, next) =
                lineAt(text, at) ?: return if (goesOn) lines.toString() to text.length else null
            if (line.trimEnd(' ', '\t') in close) return lines.toString() to next
            val reads = if (lines.isEmpty()) first else other
            if (!reads.matches(line)) return null
            lines.append(line).append('\n')
            at = next
        }
    }

    /** Whether [text] starts with front matter of this language that's still open at its end. */
    fun isOpenIn(text: String): Boolean = at(text) == null && at(text, goesOn = true) != null

    companion object {
        /**
         * YAML: keys and their values, items of lists, the lines a value goes on on, indented,
         * comments and blank lines.
         */
        val YAML =
            FrontMatter(
                fence = "---",
                close = setOf("---", "..."),
                first = Regex("""[\w"'][^:]*:(?:[ \t].*)?"""),
                other = Regex("""[\w"'][^:]*:(?:[ \t].*)?|-(?:[ \t].*)?|[ \t]+\S.*|#.*|[ \t]*"""),
            )

        /** TOML: keys and their values, tables, comments and blank lines. */
        val TOML =
            FrontMatter(
                fence = "+++",
                close = setOf("+++"),
                first = Regex("""[ \t]*[\w"'.-][^=]*=.*|[ \t]*\[.*][ \t]*(?:#.*)?"""),
                other =
                    Regex("""[ \t]*[\w"'.-][^=]*=.*|[ \t]*\[.*][ \t]*(?:#.*)?|[ \t]*(?:#.*)?"""),
            )

        /**
         * The line of [text] that starts at [start], and where the next starts; null past its end.
         */
        fun lineAt(text: String, start: Int): Pair<String, Int>? {
            if (start >= text.length) return null
            var end = start
            while (end < text.length && text[end] != '\n' && text[end] != '\r') end++
            val next = if (text.startsWith("\r\n", end)) end + 2 else minOf(end + 1, text.length)
            return text.substring(start, end) to next
        }
    }
}
