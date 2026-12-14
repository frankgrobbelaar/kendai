package io.github.frankgrobbelaar.kendai.convert

import org.junit.Assert.assertEquals
import org.junit.Test

/** UTF-8 read as it is, and the bytes in it that aren't UTF-8 as Windows-1252 reads them. */
class MendedUtf8Test {
    @Test
    fun `UTF-8 reads as it is, and a stray byte as Windows-1252 reads it`() {
        val bytes = "Café, it".toByteArray() + bytes(0x92) + "s naïve 😀"

        assertEquals("Café, it’s naïve 😀", String(bytes, MendedUtf8))
    }

    @Test
    fun `bytes UTF-8 doesn't allow are stray, each read on its own`() {
        val strays =
            listOf(
                // A letter cut short by the next.
                bytes(0xE9, 0x74) to "ét",
                // Letters spelled in more bytes than they need.
                bytes(0xC0, 0xAF) to "À¯",
                bytes(0xE0, 0x80, 0x80) to "à€€",
                // Half of one of UTF-16's pairs.
                bytes(0xED, 0xA0, 0x80) to "í\u00A0€",
                // Past Unicode's last letter.
                bytes(0xF5, 0x80) to "õ€",
            )

        for ((stray, read) in strays) assertEquals(read, String(stray, MendedUtf8))
    }

    @Test
    fun `a letter cut short by the end is a replacement, or left for the bytes to come`() {
        val cut = bytes(0x41, 0xE3, 0x81)

        assertEquals("A\uFFFD", String(cut, MendedUtf8))
        assertEquals("A", decoded(cut, MendedUtf8))
    }

    private fun bytes(vararg bytes: Int) = ByteArray(bytes.size) { bytes[it].toByte() }

    private operator fun ByteArray.plus(text: String) = this + text.toByteArray()
}
