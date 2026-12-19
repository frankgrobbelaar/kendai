package io.github.frankgrobbelaar.kendai.books

import java.io.IOException
import java.io.OutputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A comic in an archive read front to back, as libarchive reads a RAR, a 7z or a tar: here one made
 * up in memory, as Robolectric can't load libarchive's native code.
 */
class LibarchiveComicTest {
    @get:Rule val folder = TemporaryFolder()

    /** Nemo's [count] pages, each [each] made-up bytes, stored last first. */
    private fun backwards(count: Int, each: Int = 10) =
        Archive((count downTo 1).map { "Nemo/page$it.jpg" to ByteArray(each) { _ -> it.toByte() } })

    private fun Archive.comic(listed: (Float) -> Unit = {}) =
        LibarchiveComic.of("Nemo.cbr", size, folder.newFolder(), listed, { true }) { open() }

    @Test
    fun `a comic stored out of order is read through once, however its pages are turned`() =
        runTest {
            val archive = backwards(30)
            val comic = archive.comic()

            for (page in (0 until 30) + listOf(29, 0, 15)) {
                assertArrayEquals(ByteArray(10) { (page + 1).toByte() }, comic.bytes(page))
            }

            // Once to list it, and once to read it.
            assertEquals(2, archive.opened)
            comic.close()
        }

    @Test
    fun `out of order, the pictures kept are those nearest the page, in the room there is`() =
        runTest {
            val archive = backwards(30)
            val cache = folder.newFolder()
            val comic =
                LibarchiveComic.of("Nemo.cbr", archive.size, cache, {}, { true }, mostKept = 50) {
                    archive.open()
                }

            comic.bytes(0)
            // Fifty bytes: the page, and the four after it, read on the way to it.
            assertEquals(listOf("0", "1", "2", "3", "4"), cache.list()?.sorted())
            for (page in 1..4) comic.bytes(page)
            assertEquals(2, archive.opened)

            // One that wasn't kept is read from the start again.
            assertArrayEquals(ByteArray(10) { 6 }, comic.bytes(5))
            assertEquals(3, archive.opened)
            assertEquals(listOf("3", "4", "5", "6", "7"), cache.list()?.sorted())
            comic.close()
        }

    @Test
    fun `a comic lets go of the file it holds open once it's closed`() = runTest {
        val archive = backwards(3)
        var held = true
        val comic =
            LibarchiveComic.of(
                "Nemo.cbr",
                archive.size,
                folder.newFolder(),
                {},
                { true },
                held = AutoCloseable { held = false },
            ) {
                archive.open()
            }
        comic.bytes(0)
        assertTrue(held)

        comic.close()

        assertFalse(held)
    }

    @Test
    fun `listing an archive says how far it's got, a percent at a time`() = runTest {
        val said = mutableListOf<Float>()

        backwards(10).comic { said += it }.close()

        // Not at the first entry, as a 7z's list of its entries comes with it, from its end.
        assertEquals((20..100 step 10).toList(), said.map { (it * 100).roundToInt() })
    }

    /** An archive of [entries], counting how often it's [opened]. */
    private class Archive(private val entries: List<Pair<String, ByteArray>>) {
        var opened = 0
        val size = entries.sumOf { it.second.size.toLong() }

        fun open(): ArchiveEntries {
            opened++
            return Reading()
        }

        private inner class Reading : ArchiveEntries {
            override var read = 0
            override var position = 0L
            override val isFile = true

            private val current
                get() = entries[read - 1]

            override val name
                get() = current.first

            override val size
                get() = current.second.size.toLong()

            override fun next(): Boolean {
                if (read == entries.size) return false
                read++
                position += current.second.size
                return true
            }

            override fun copyTo(to: OutputStream, max: Int) {
                if (current.second.size > max) throw IOException("${current.first} is too big")
                to.write(current.second)
            }

            override fun close() = Unit
        }
    }
}
