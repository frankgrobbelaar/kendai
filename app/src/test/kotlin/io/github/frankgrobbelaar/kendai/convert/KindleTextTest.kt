package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.KindleRecords
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class KindleTextTest {
    @Test
    fun `PalmDOC's copies, folded spaces and runs read back as the text`() {
        val text =
            ("Down, down, down. Would the fall never come to an end? " +
                    "Down, down, down. Café, naïve, “quoted”.\u0001\u0000 aaaaaaaaaaaaaaaaaaaa")
                .toByteArray()

        assertArrayEquals(text, PalmDoc.unpack(KindleRecords.palmDoc(text)))
    }

    @Test
    fun `a copy from before the text's start is damage`() {
        assertThrows(IOException::class.java) {
            PalmDoc.unpack(byteArrayOf('a'.code.toByte(), 0x80.toByte(), 0x18))
        }
    }

    @Test
    fun `trailing entries come off each record, a split character's bytes too`() {
        val text = "Hello, “world”".toByteArray()
        for (flags in listOf(0b0, 0b1, 0b10, 0b111, 0b1000_0000_0000_0011)) {
            val record = KindleRecords.textRecords(text, flags) { it }.single()

            assertArrayEquals(
                "flags $flags",
                text,
                KindleText.withoutTrailingEntries(record, flags),
            )
        }
    }

    @Test
    fun `a trailing entry's size can take more than a byte`() {
        val text = "Hello".toByteArray()
        // 198 bytes, then their size counting itself, 200, written backwards: 1 marked, then 72.
        val record = text + ByteArray(198) { 9 } + byteArrayOf(0x81.toByte(), 0x48)

        assertArrayEquals(text, KindleText.withoutTrailingEntries(record, 0b10))
    }

    private val phrases =
        listOf("the ", "cat ", "sat ", "on ", "mat", ".", " ", "\n", "A ", "").map {
            it.toByteArray()
        }

    @Test
    fun `HUFF CDIC codes read back as their phrases, phrases made of codes too`() {
        // The last phrase is codes itself: "the cat ".
        val nested = KindleRecords.Dictionary(phrases).encode(listOf(0, 1))
        val dictionary = KindleRecords.Dictionary(phrases.dropLast(1) + listOf(nested)) { it != 9 }
        val data = dictionary.encode(listOf(8, 0, 1, 2, 3, 0, 4, 5, 6, 9, 2, 5, 7))

        val text = HuffCdic.read(dictionary.huff, dictionary.cdics).unpack(data)

        assertEquals("A the cat sat on the mat. the cat sat .\n", text.decodeToString())
    }

    @Test
    fun `a phrase made of itself is damage`() {
        val dictionary = KindleRecords.Dictionary(phrases) { it != 0 }
        val itself = dictionary.encode(listOf(0))
        val looped = KindleRecords.Dictionary(listOf(itself) + phrases.drop(1)) { it != 0 }

        assertThrows(IOException::class.java) {
            HuffCdic.read(looped.huff, looped.cdics).unpack(looped.encode(listOf(0)))
        }
    }

    @Test
    fun `a dictionary that isn't one is damage`() {
        val dictionary = KindleRecords.Dictionary(phrases)

        assertThrows(IOException::class.java) {
            HuffCdic.read(dictionary.cdics.first(), dictionary.cdics)
        }
        assertThrows(IOException::class.java) {
            HuffCdic.read(dictionary.huff, listOf(dictionary.huff))
        }
    }
}
