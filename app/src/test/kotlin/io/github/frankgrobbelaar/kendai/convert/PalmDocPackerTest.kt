package io.github.frankgrobbelaar.kendai.convert

import java.util.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PalmDocPackerTest {
    private fun roundTrip(data: ByteArray): ByteArray {
        val packed = PalmDocPacker.pack(data)
        assertArrayEquals(data, PalmDoc.unpack(packed))
        return packed
    }

    @Test
    fun `nothing packs to nothing`() {
        assertEquals(0, roundTrip(ByteArray(0)).size)
    }

    @Test
    fun `every byte there is comes back as it was`() {
        val random = Random(7)
        val all =
            ByteArray(BYTES) { (it % 256).toByte() } + ByteArray(BYTES).also(random::nextBytes)

        roundTrip(all)
    }

    @Test
    fun `random records of every length come back as they were`() {
        val random = Random(11)
        for (length in listOf(1, 2, 3, 7, 8, 9, 100, 4095, 4096)) {
            roundTrip(ByteArray(length).also(random::nextBytes))
        }
    }

    @Test
    fun `text that repeats gets much smaller`() {
        val text = "Café and “quotes”, again. ".repeat(160).toByteArray()

        val packed = roundTrip(text)

        assertTrue("${packed.size} of ${text.size}", packed.size < text.size / 4)
    }

    @Test
    fun `a space goes into the letter after it`() {
        val packed = roundTrip(" a b".toByteArray())

        // Two folded pairs, each one byte: the letter with its high bit set.
        assertArrayEquals(byteArrayOf(0xE1.toByte(), 0xE2.toByte()), packed)
    }

    @Test
    fun `bytes that can't stand for themselves go in runs of up to eight`() {
        val bytes = ByteArray(20) { (0x80 + it).toByte() }

        val packed = roundTrip(bytes)

        // Runs of 8, 8 and 4, each after its length.
        assertEquals(bytes.size + 3, packed.size)
        assertEquals(8, packed[0].toInt())
    }

    @Test
    fun `copies come from up to 2,047 bytes back, and no further`() {
        val random = Random(3)
        val phrase = "abcdefghij".toByteArray()
        val other = "0123456789".toByteArray()
        for ((gap, saves) in listOf(2037 to 8, 2038 to 0, 2100 to 0)) {
            val filler = ByteArray(gap) { (0x41 + random.nextInt(26)).toByte() }

            val copied = roundTrip(phrase + filler + phrase)
            val plain = roundTrip(phrase + filler + other)

            // Within reach the second phrase is one two-byte copy, not ten bytes.
            assertEquals("gap $gap", saves, plain.size - copied.size)
        }
    }

    private companion object {
        const val BYTES = 600
    }
}
