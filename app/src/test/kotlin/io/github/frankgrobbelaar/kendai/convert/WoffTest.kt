package io.github.frankgrobbelaar.kendai.convert

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.DeflaterOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A WOFF font of a TrueType font's [tables], by tag, as an encoder writes one: those [packed]
 * compressed with zlib, the others as they are, each table's checksum its place among them.
 */
internal fun woffOf(
    tables: Map<String, ByteArray>,
    packed: Set<String> = emptySet(),
    signature: String = "wOFF",
): ByteArray {
    val stored = tables.mapValues { (tag, data) ->
        if (tag !in packed) data
        else
            ByteArrayOutputStream()
                .also { out -> DeflaterOutputStream(out).use { it.write(data) } }
                .toByteArray()
    }
    var at = 44 + 20 * tables.size
    val starts = stored.values.map { data -> at.also { at += (data.size + 3) and 3.inv() } }
    val woff = ByteBuffer.allocate(at)
    woff.put(signature.toByteArray()).putInt(0x00010000).putInt(at)
    // How many tables, and then sizes, versions, metadata and private data, none of them read.
    woff.putShort(tables.size.toShort()).putShort(0).putInt(0).putInt(0).putInt(0)
    woff.putInt(0).putInt(0).putInt(0).putInt(0)
    for (tag in tables.keys.sorted()) {
        val i = tables.keys.indexOf(tag)
        woff.put(tag.toByteArray()).putInt(starts[i]).putInt(stored.getValue(tag).size)
        woff.putInt(tables.getValue(tag).size).putInt(i + 1)
    }
    stored.values.forEachIndexed { i, data ->
        System.arraycopy(data, 0, woff.array(), starts[i], data.size)
    }
    return woff.array()
}

class WoffTest {
    /** A font's tables, by tag: a `head` with a checksum adjustment to work out, and two more. */
    private val tables =
        linkedMapOf(
            "name" to ByteArray(100) { (it % 7).toByte() },
            "head" to ByteArray(54) { (it + 1).toByte() },
            "cmap" to ByteArray(33) { (it * 3).toByte() },
        )

    @Test
    fun `a WOFF font is the font it holds again, its tables in order and its checksum right`() {
        val font =
            ByteBuffer.wrap(checkNotNull(Woff.fontOf(woffOf(tables, packed = setOf("name")))))

        assertEquals(0x00010000, font.getInt(0))
        assertEquals(listOf<Short>(3, 32, 1, 16), (4..10 step 2).map { font.getShort(it) })
        val records = (0 until 3).map { 12 + it * 16 }
        assertEquals(listOf("cmap", "head", "name"), records.map { String(font.array(), it, 4) })
        for (record in records) {
            val tag = String(font.array(), record, 4)
            val start = font.getInt(record + 8)
            val data = font.array().copyOfRange(start, start + font.getInt(record + 12))
            assertEquals(0, start % 4)
            // All but the head's checksum adjustment, which is worked out again.
            val kept = { bytes: ByteArray ->
                if (tag == "head") bytes.copyOfRange(0, 8) + bytes.copyOfRange(12, 54) else bytes
            }
            assertArrayEquals(kept(tables.getValue(tag)), kept(data))
        }
        var sum = 0
        for (word in 0 until font.capacity() / 4) sum += font.getInt(word * 4)
        assertEquals(0xB1B0AFBA.toInt(), sum)
    }

    @Test
    fun `a WOFF 2 font, or a damaged one, isn't`() {
        assertNull(Woff.fontOf(woffOf(tables, signature = "wOF2")))
        assertNull(Woff.fontOf(woffOf(tables).copyOf(100)))
    }

    @Test
    fun `a table outside the file, over another or packed larger than it is makes it damaged`() {
        val woff = woffOf(tables)
        // The directory lists the tables by tag: cmap, head, then name.
        val cmap = 0
        val head = 1
        val name = 2
        val nameAt = ByteBuffer.wrap(woff).getInt(entryAt(name) + 4)

        assertNotNull(Woff.fontOf(woff))
        assertNull(Woff.fontOf(woff.with(cmap, offset = woff.size - 8)))
        assertNull(Woff.fontOf(woff.with(cmap, offset = 0)))
        assertNull(Woff.fontOf(woff.with(cmap, offset = -4)))
        assertNull(Woff.fontOf(woff.with(head, offset = nameAt + 8)))
        assertNull(Woff.fontOf(woff.with(cmap, packed = 34)))
    }

    @Test
    fun `a table that doesn't unpack to its length makes it damaged`() {
        val woff = woffOf(tables, packed = setOf("name"))

        assertNotNull(Woff.fontOf(woff))
        assertNull(Woff.fontOf(woff.with(2, length = 101)))
        assertNull(Woff.fontOf(woffOf(tables).with(2, length = 101)))
    }

    @Test
    fun `a font larger than a Kindle book's is left out before any table is unpacked`() {
        val blank = ByteArray(12 * 1024 * 1024)
        val head = tables.getValue("head")
        val two = mapOf("glyf" to blank, "head" to head, "loca" to blank)
        val three = two + ("cmap" to blank)

        val font = Woff.fontOf(woffOf(two, packed = setOf("glyf", "loca")))
        assertEquals(12 + 3 * 16 + 2 * blank.size + 56, font?.size)
        assertNull(Woff.fontOf(woffOf(three, packed = setOf("cmap", "glyf", "loca"))))
    }

    /** Where the directory's [entry] starts. */
    private fun entryAt(entry: Int) = 44 + entry * 20

    /** This WOFF with its directory's [entry] saying its table is elsewhere, or other sizes. */
    private fun ByteArray.with(
        entry: Int,
        offset: Int? = null,
        packed: Int? = null,
        length: Int? = null,
    ): ByteArray {
        val woff = ByteBuffer.wrap(copyOf())
        offset?.let { woff.putInt(entryAt(entry) + 4, it) }
        packed?.let { woff.putInt(entryAt(entry) + 8, it) }
        length?.let { woff.putInt(entryAt(entry) + 12, it) }
        return woff.array()
    }
}
