package io.github.frankgrobbelaar.kendai.library

import org.junit.Assert.assertEquals
import org.junit.Test

class PlainTextTest {
    /** [bytes] read as a page whose `<meta>` tag says they're in [label]. */
    private fun read(label: String, vararg bytes: Int): String {
        val meta = """<meta charset="$label">""".toByteArray()
        return PlainText.htmlTextOf(meta + ByteArray(bytes.size) { bytes[it].toByte() })
            .substringAfter('>')
    }

    @Test
    fun `an encoding's label means what it means to browsers, not to Java`() {
        // Each is a character the label's encoding has to a browser, and Java's doesn't.
        assertEquals("丂", read("gb2312", 0x81, 0x40))
        assertEquals("갂", read("euc-kr", 0x81, 0x41))
        assertEquals("갂", read("ks_c_5601-1987", 0x81, 0x41))
        assertEquals("①", read("shift_jis", 0x87, 0x40))
        assertEquals("€", read("iso-8859-9", 0x80))
        assertEquals("€", read("tis-620", 0x80))
        assertEquals("㇀", read("big5", 0x88, 0x40))
    }

    @Test
    fun `a label Java doesn't know is read as browsers read it`() {
        assertEquals("Ä", read("macintosh", 0x80))
        assertEquals("А", read("x-mac-cyrillic", 0x80))
        assertEquals("є", read("koi8-ru", 0xA4))
        assertEquals("א", read("iso-8859-8-i", 0xE0))
        assertEquals("Ą", read("x-cp1250", 0xA5))
    }

    @Test
    fun `a label that isn't the WHATWG's is passed over, and the page is read as its bytes are`() {
        // UTF-8's é, which UTF-32 and EBCDIC would read as something else.
        assertEquals("é", read("utf-32", 0xC3, 0xA9))
        assertEquals("é", read("IBM037", 0xC3, 0xA9))
        assertEquals("é", read("x-unknown", 0xC3, 0xA9))
    }

    @Test
    fun `a label is read whatever its case and the spaces around it`() {
        assertEquals("丂", read(" GB2312 ", 0x81, 0x40))
    }

    @Test
    fun `text is UTF-8 while its letters read as UTF-8 outnumber its stray bytes four to one`() {
        // A Windows-1252 é, as a guide's own test has it.
        val stray = byteArrayOf(0xE9.toByte())

        assertEquals("éééé\uFFFD", PlainText.textOf("éééé".toByteArray() + stray))
        assertEquals("Ã©Ã©Ã©é", PlainText.textOf("ééé".toByteArray() + stray))
    }
}
