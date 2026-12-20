package io.github.frankgrobbelaar.kendai.convert

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CharsetDecoder
import java.nio.charset.CharsetEncoder
import java.nio.charset.CoderResult

/**
 * An encoding a plain-text guide was written in, which converting it to UTF-8 reads it with: UTF-8
 * itself, for a guide that's mostly UTF-8, mending the bytes that aren't; those of Japan, DOS,
 * Europe, Russia, China and Korea; and UTF-16, which kendai doesn't read as it is. Each is the
 * first of its [charsets] the device has: a Windows code page ahead of the standard it extends, as
 * guides were mostly written on Windows. Their order breaks ties in the ranking: UTF-8,
 * Windows-1252 and DOS's first, as most guides are written in them, so a French guide's "è" isn't
 * Windows-1250's "č", nor a price's "£" KOI8-R's "ё"; and DOS's before Shift-JIS, which reads its
 * box drawing as half-width kana.
 */
enum class TextEncoding(val label: String, private vararg val charsets: String) {
    Utf8("UTF-8"),
    Windows1252("Windows-1252", "windows-1252"),
    Dos("Code page 437", "IBM437"),
    ShiftJis("Shift-JIS", "windows-31j", "Shift_JIS"),
    EucJp("EUC-JP", "EUC-JP"),
    Windows1250("Windows-1250", "windows-1250"),
    Windows1251("Windows-1251", "windows-1251"),
    Koi8R("KOI8-R", "KOI8-R"),
    Gb18030("GB18030", "GB18030"),
    Big5("Big5", "windows-950", "x-windows-950", "Big5"),
    EucKr("EUC-KR", "windows-949", "x-windows-949", "EUC-KR"),
    Utf16Le("UTF-16 LE", "UTF-16LE"),
    Utf16Be("UTF-16 BE", "UTF-16BE");

    /**
     * The charset it's read with: UTF-8 mended ([MendedUtf8]), or the device's; Android may not
     * have DOS's code page, so kendai has its own.
     */
    val charset: Charset by lazy {
        val name = charsets.firstOrNull(Charset::isSupported)
        when {
            this == Utf8 -> MendedUtf8
            name != null -> Charset.forName(name)
            this == Dos -> DosCharset
            else -> error("This device has no charset for $label")
        }
    }

    /** Whether it's UTF-16, two bytes to a letter, rather than ASCII and more. */
    val wide: Boolean
        get() = this == Utf16Le || this == Utf16Be
}

/**
 * Code page 437, the IBM PC's, for reading alone: ASCII, then the accented letters, box drawing and
 * Greek of DOS's upper half, as Unicode's mapping of it has them.
 */
internal object DosCharset : Charset("x-kendai-ibm437", null) {
    override fun contains(cs: Charset): Boolean = cs == this

    override fun canEncode(): Boolean = false

    override fun newEncoder(): CharsetEncoder =
        throw UnsupportedOperationException("Kendai only reads code page 437")

    override fun newDecoder(): CharsetDecoder =
        object : CharsetDecoder(this, 1f, 1f) {
            override fun decodeLoop(input: ByteBuffer, out: CharBuffer): CoderResult {
                while (input.hasRemaining()) {
                    if (!out.hasRemaining()) return CoderResult.OVERFLOW
                    val byte = input.get().toInt() and BYTE
                    out.put(if (byte < UPPER) byte.toChar() else UPPER_HALF[byte - UPPER])
                }
                return CoderResult.UNDERFLOW
            }
        }

    private const val BYTE = 0xFF
    private const val UPPER = 0x80

    /** Bytes 0x80 to 0xFF, as Unicode's CP437.TXT maps them. */
    internal const val UPPER_HALF =
        "ÇüéâäàåçêëèïîìÄÅÉæÆôöòûùÿÖÜ¢£¥₧ƒ" +
            "áíóúñÑªº¿⌐¬½¼¡«»░▒▓│┤╡╢╖╕╣║╗╝╜╛┐" +
            "└┴┬├─┼╞╟╚╔╩╦╠═╬╧╨╤╥╙╘╒╓╫╪┘┌█▄▌▐▀" +
            "αßΓπΣσµτΦΘΩδ∞φε∩≡±≥≤⌠⌡÷≈°∙·√ⁿ²■\u00A0"
}
