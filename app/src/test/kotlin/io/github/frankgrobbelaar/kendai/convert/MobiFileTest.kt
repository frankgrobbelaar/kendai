package io.github.frankgrobbelaar.kendai.convert

import android.graphics.Color
import io.github.frankgrobbelaar.kendai.convert.EpubSamples.Page
import io.github.frankgrobbelaar.kendai.library.u16
import io.github.frankgrobbelaar.kendai.library.u32
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The file a conversion writes, read byte by byte as the MobileRead wiki's pages on the Palm
 * database, the MOBI header, EXTH and PalmDOC describe it, not through kendai's own reader.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MobiFileTest {
    @get:Rule val folder = TemporaryFolder()

    private val cover = EpubSamples.jpeg(Color.RED)
    private val plate = EpubSamples.jpeg(Color.BLUE)

    /**
     * A book whose first chapter is 3-byte characters, so a record of 4,096 bytes ends inside one,
     * with a cover and a picture.
     */
    private val mobi: ByteArray by lazy {
        val epub =
            EpubSamples.write(
                File(folder.root, "Tale.epub"),
                chapters =
                    listOf(
                        Page(
                            "one.xhtml",
                            "<h1>One</h1><p>" +
                                "字".repeat(5000) +
                                "<img src='images/plate.jpg'/></p>",
                        ),
                        Page("two.xhtml", "<h1>Two</h1><p>" + "ab".repeat(3000) + "</p>"),
                    ),
                pictures = mapOf("cover.jpg" to cover, "plate.jpg" to plate),
                cover = "cover.jpg",
                metadata =
                    "<dc:publisher>Analytical Press</dc:publisher><dc:date>1843-10-01</dc:date>" +
                        "<dc:description>Notes.</dc:description>" +
                        "<dc:identifier opf:scheme='ISBN'>9780140449136</dc:identifier>",
            )
        File(folder.root, "Tale.mobi").also { EpubToMobi.write(epub, it) {} }.readBytes()
    }

    private val count
        get() = mobi.u16(76)

    private fun offset(record: Int) = mobi.u32(78 + 8 * record).toInt()

    private fun record(index: Int): ByteArray =
        mobi.copyOfRange(offset(index), if (index + 1 < count) offset(index + 1) else mobi.size)

    private val zero
        get() = record(0)

    /** The text records, each as the text it holds and what follows it in the record. */
    private fun textRecords(): List<Pair<ByteArray, ByteArray>> =
        (1..zero.u16(8)).map { i ->
            // The entry's last byte says in its low two bits how many bytes come before it; the
            // text is what's left, worked out here, not by the reader's own code.
            val data = record(i)
            val entry = (data.last().toInt() and 3) + 1
            PalmDoc.unpack(data.copyOf(data.size - entry)) to
                data.copyOfRange(data.size - entry, data.size)
        }

    @Test
    fun `the Palm database's header and its list of records are as the wiki says`() {
        val name = mobi.copyOfRange(0, 32)

        assertEquals("A Tale", String(name, 0, 6))
        assertTrue(name.drop(6).all { it.toInt() == 0 })
        assertEquals(0, mobi.u16(32))
        assertEquals(0, mobi.u16(34))
        // Created and changed now, in seconds; never backed up, no changes counted, no app info.
        assertTrue(mobi.u32(36) > 1_600_000_000L)
        assertEquals(mobi.u32(36), mobi.u32(40))
        assertTrue((44 until 60 step 4).all { mobi.u32(it) == 0L })
        assertEquals("BOOKMOBI", String(mobi, 60, 8))
        assertEquals(count.toLong(), mobi.u32(68))
        assertEquals(0L, mobi.u32(72))
        // Record 0 comes after the list and two bytes of gap, and each record's id is its number.
        assertEquals(78 + 8 * count + 2, offset(0))
        assertEquals(0, mobi.u16(78 + 8 * count))
        for (i in 0 until count) {
            assertEquals(i.toLong(), mobi.u32(78 + 8 * i + 4))
            if (i > 0) assertTrue(offset(i) > offset(i - 1))
        }
        assertEquals(mobi.size - 4, offset(count - 1))
        assertArrayEquals(byteArrayOf(0xE9.toByte(), 0x8E.toByte(), 0x0D, 0x0A), record(count - 1))
    }

    @Test
    fun `record 0 has the PalmDOC header and the MOBI header the wiki describes`() {
        val textLength = textRecords().sumOf { it.first.size }
        val textRecords = (textLength + 4095) / 4096

        // PalmDOC: compression 2, the text's length and records, 4,096 a record, no encryption.
        assertEquals(2, zero.u16(0))
        assertEquals(textLength.toLong(), zero.u32(4))
        assertEquals(textRecords, zero.u16(8))
        assertEquals(4096, zero.u16(10))
        assertEquals(0, zero.u16(12))
        // MOBI: its header is 232 bytes, a book, in UTF-8, version 6.
        assertEquals("MOBI", String(zero, 16, 4))
        assertEquals(232L, zero.u32(20))
        assertEquals(2L, zero.u32(24))
        assertEquals(65001L, zero.u32(28))
        assertEquals(6L, zero.u32(36))
        // English is Windows language 9.
        assertEquals(9L, zero.u32(92))
        assertTrue((40 until 80 step 4).all { zero.u32(it) == 0xFFFFFFFFL })
        val firstImage = textRecords + 1L
        assertEquals(firstImage, zero.u32(80))
        assertEquals(firstImage, zero.u32(108))
        assertEquals(6L, zero.u32(104))
        // No Huffman compression; EXTH present; no DRM.
        assertTrue((112 until 128 step 4).all { zero.u32(it) == 0L })
        assertEquals(0x50L, zero.u32(128))
        assertEquals(0xFFFFFFFFL, zero.u32(168))
        // Content is records 1 to the last picture, with the cover, its thumbnail and the plate.
        assertEquals(1, zero.u16(192))
        assertEquals(textRecords + 3, zero.u16(194))
        // FLIS and FCIS follow the pictures, the end of file last, and one multibyte entry a
        // record.
        assertEquals(textRecords + 4L, zero.u32(208))
        assertEquals(textRecords + 5L, zero.u32(200))
        assertEquals(1L, zero.u32(204))
        assertEquals(1L, zero.u32(212))
        assertEquals(1, zero.u16(242))
        assertEquals(textRecords + 6 + 1, count)
        assertEquals(0xFFFFFFFFL, zero.u32(244))
        assertEquals("FLIS", String(record(textRecords + 4), 0, 4))
        val fcis = record(textRecords + 5)
        assertEquals("FCIS", String(fcis, 0, 4))
        assertEquals(textLength.toLong(), fcis.u32(20))
        assertEquals(44, fcis.size)
        assertEquals(36, record(textRecords + 4).size)
    }

    @Test
    fun `the EXTH records and the title follow the headers, padded to whole words`() {
        val exth = 16 + 232
        assertEquals("EXTH", String(zero, exth, 4))
        val length = zero.u32(exth + 4).toInt()
        val records = zero.u32(exth + 8).toInt()
        // The length leaves out the padding, which makes the records a whole number of words.
        val padded = (length + 3) / 4 * 4
        val found = mutableMapOf<Int, ByteArray>()
        var at = exth + 12
        repeat(records) {
            val size = zero.u32(at + 4).toInt()
            found[zero.u32(at).toInt()] = zero.copyOfRange(at + 8, at + size)
            at += size
        }
        assertTrue(zero.copyOfRange(at, exth + padded).all { it.toInt() == 0 })
        fun text(type: Int) = String(found.getValue(type))
        assertEquals("Ada Lovelace", text(100))
        assertEquals("Analytical Press", text(101))
        assertEquals("Notes.", text(103))
        assertEquals("9780140449136", text(104))
        assertEquals("1843-10-01", text(106))
        assertEquals("A Tale", text(503))
        assertEquals("en", text(524))
        // The cover is the first picture, its thumbnail the second, counting from 0.
        assertEquals(0L, found.getValue(201).u32(0))
        assertEquals(1L, found.getValue(202).u32(0))
        assertEquals(null, found[527])
        // The title, where the header says, with two zero bytes at least after it.
        val nameAt = zero.u32(84).toInt()
        assertEquals(exth + padded, nameAt)
        assertEquals("A Tale", String(zero, nameAt, zero.u32(88).toInt()))
        assertTrue(zero.size >= nameAt + 6 + 2)
        assertEquals(0, zero.size % 4)
    }

    @Test
    fun `text records hold 4,096 bytes each, with the end of a split character after them`() {
        val records = textRecords()

        assertTrue(records.size > 3)
        assertTrue(records.dropLast(1).all { it.first.size == 4096 })
        var split = 0
        records.dropLast(1).forEachIndexed { i, (text, entry) ->
            // The entry's last byte says how many bytes of the next record's start it repeats.
            val carried = entry.last().toInt()
            assertEquals(carried + 1, entry.size)
            val next = records[i + 1].first
            assertArrayEquals(next.copyOf(carried), entry.copyOf(carried))
            if (carried > 0) split++
            // A character is split exactly when the next record starts inside one.
            assertEquals(next[0].toInt() and 0xC0 == 0x80, carried > 0)
            assertTrue(text.isNotEmpty())
        }
        assertTrue("$split records end between a character's bytes", split > 0)
        assertEquals(0, records.last().second.single().toInt())
    }

    @Test
    fun `the pictures are records after the text, the cover first`() {
        val textRecords = zero.u16(8)

        assertArrayEquals(cover, record(textRecords + 1))
        assertEquals(0xFF.toByte(), record(textRecords + 2)[0])
        assertArrayEquals(plate, record(textRecords + 3))
    }
}
