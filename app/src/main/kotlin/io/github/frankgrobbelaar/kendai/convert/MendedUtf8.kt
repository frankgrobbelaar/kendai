package io.github.frankgrobbelaar.kendai.convert

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CharsetDecoder
import java.nio.charset.CharsetEncoder
import java.nio.charset.CoderResult

/**
 * UTF-8, for reading alone, mended: a stray byte, one that's no part of a letter as UTF-8 spells
 * them, is read as Windows-1252 reads it, so a guide written in UTF-8 that a few letters pasted
 * from Windows got into, such as a curly quote, reads as it was meant to; a letter cut short by the
 * end of the text shows as U+FFFD. Kendai reads the UTF-8 itself, by Unicode's table of it
 * ([WellFormed]), as Android's own decoder needn't say where a stray byte it found was.
 */
internal object MendedUtf8 : Charset("x-kendai-utf-8-mended", null) {
    override fun contains(cs: Charset): Boolean = cs == this

    override fun canEncode(): Boolean = false

    override fun newEncoder(): CharsetEncoder =
        throw UnsupportedOperationException("Kendai only reads mended UTF-8")

    override fun newDecoder(): CharsetDecoder =
        object : CharsetDecoder(this, 1f, 1f) {
            override fun decodeLoop(input: ByteBuffer, out: CharBuffer): CoderResult {
                while (input.hasRemaining()) {
                    val at = input.position()
                    val length = input.letterLengthAt(at)
                    // The rest of the letter is still to come.
                    if (length == CUT_SHORT) break
                    val letter =
                        if (length == STRAY) strays[input.byteAt(at)].code
                        else input.letterAt(at, length)
                    if (out.remaining() < Character.charCount(letter)) return CoderResult.OVERFLOW
                    if (Character.isBmpCodePoint(letter)) {
                        out.put(letter.toChar())
                    } else {
                        out.put(Character.highSurrogate(letter)).put(Character.lowSurrogate(letter))
                    }
                    input.position(at + if (length == STRAY) 1 else length)
                }
                return CoderResult.UNDERFLOW
            }
        }

    /** Each byte as Windows-1252 reads it, as Android does ([Windows1252Charset]). */
    private val strays: String by lazy {
        String(ByteArray(BYTE + 1) { it.toByte() }, Windows1252Charset)
    }
}

/**
 * Unicode's table of well-formed UTF-8 (table 3-7 of its standard), for the letters that take more
 * than a byte: those up to each code point start with one of its [leads], then one of its [second]
 * bytes, then 80 to BF for each byte more of their [length]. So no letter is spelled in more bytes
 * than it needs, nor is half of one of UTF-16's pairs, nor one past Unicode's last.
 */
private enum class WellFormed(val leads: IntRange, val second: IntRange, val length: Int) {
    UpTo7FF(0xC2..0xDF, 0x80..0xBF, 2),
    UpToFFF(0xE0..0xE0, 0xA0..0xBF, 3),
    UpToCFFF(0xE1..0xEC, 0x80..0xBF, 3),
    UpToD7FF(0xED..0xED, 0x80..0x9F, 3),
    UpToFFFF(0xEE..0xEF, 0x80..0xBF, 3),
    UpTo3FFFF(0xF0..0xF0, 0x90..0xBF, 4),
    UpToFFFFF(0xF1..0xF3, 0x80..0xBF, 4),
    UpTo10FFFF(0xF4..0xF4, 0x80..0x8F, 4);

    /** The bytes the letter's byte [index] can be, counting its lead byte as 0. */
    fun allowedAt(index: Int): IntRange = if (index == 1) second else FOLLOWING

    companion object {
        private val FOLLOWING = 0x80..0xBF

        /**
         * The row for the letters [lead] starts; null for ASCII, or a byte no letter starts with.
         */
        fun of(lead: Int): WellFormed? = entries.firstOrNull { lead in it.leads }
    }
}

/**
 * How many bytes the letter from [at] takes, as UTF-8 spells it: [STRAY] if the byte there is no
 * part of one, being one no letter starts with, or a letter's first byte that the bytes it should
 * have don't follow; [CUT_SHORT] if the bytes end before the letter does.
 */
private fun ByteBuffer.letterLengthAt(at: Int): Int {
    val lead = byteAt(at)
    val form = WellFormed.of(lead)
    // Past the bytes that follow the lead as its letter's should, as far as there are bytes.
    var end = at + 1
    if (form != null) {
        val last = minOf(at + form.length, limit())
        while (end < last && byteAt(end) in form.allowedAt(end - at)) end++
    }
    return when {
        lead < ASCII_END -> 1
        form == null -> STRAY
        end - at == form.length -> form.length
        end == limit() -> CUT_SHORT
        else -> STRAY
    }
}

/**
 * The letter UTF-8 spells in the [length] bytes from [at]: the bits of its lead byte after the 1s
 * that say its length, then six from each byte after it.
 */
private fun ByteBuffer.letterAt(at: Int, length: Int): Int {
    if (length == 1) return byteAt(at)
    var letter = byteAt(at) and (LEAD_BITS shr length)
    for (next in at + 1 until at + length) {
        letter = (letter shl FOLLOWING_BITS) or (byteAt(next) and FOLLOWING_MASK)
    }
    return letter
}

private fun ByteBuffer.byteAt(at: Int): Int = get(at).toInt() and BYTE

private const val BYTE = 0xFF
private const val ASCII_END = 0x80
private const val LEAD_BITS = 0x7F
private const val FOLLOWING_BITS = 6
private const val FOLLOWING_MASK = 0x3F

/** What [letterLengthAt] says of a stray byte, and of a letter cut short. */
private const val STRAY = 0
private const val CUT_SHORT = -1
