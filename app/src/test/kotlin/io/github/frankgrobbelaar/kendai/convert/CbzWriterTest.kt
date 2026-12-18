package io.github.frankgrobbelaar.kendai.convert

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CbzWriterTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `a comic's pages are stored in order, named by their number, with its ComicInfo`() {
        val to = File(folder.root, "clean.cbz")

        CbzWriter(to, most = 2).use {
            it.add(byteArrayOf(1, 2, 3), "jpg")
            it.add(byteArrayOf(4, 5), "png")
            it.comicInfo("<ComicInfo/>")
        }

        ZipFile(to).use { zip ->
            val entries = zip.entries().toList()
            assertEquals(listOf("0001.jpg", "0002.png", "ComicInfo.xml"), entries.map { it.name })
            assertEquals(ZipEntry.STORED, entries[0].method)
            assertArrayEquals(byteArrayOf(4, 5), zip.getInputStream(entries[1]).readBytes())
        }
    }

    @Test
    fun `a comic's page that deflates a tenth smaller or more is deflated, as some JPEGs do`() {
        val to = File(folder.root, "flat.cbz")
        // A page whose bytes repeat, as a JPEG's can over flat areas, and one whose bytes don't.
        val flat = ByteArray(64 * 1024) { (it % 16).toByte() }
        val noisy = Random(7).nextBytes(flat.size)

        CbzWriter(to, most = 2).use {
            it.add(flat, "jpg")
            it.add(noisy, "jpg")
        }

        ZipFile(to).use { zip ->
            val entries = zip.entries().toList()
            assertEquals(listOf(ZipEntry.DEFLATED, ZipEntry.STORED), entries.map { it.method })
            assertArrayEquals(flat, zip.getInputStream(entries[0]).readBytes())
            assertArrayEquals(noisy, zip.getInputStream(entries[1]).readBytes())
            // What Shrink weighs a page's own picture by against one drawn again.
            assertEquals(entries[0].compressedSize, CbzWriter.sizeInCbz(flat, "jpg"))
            assertEquals(noisy.size.toLong(), CbzWriter.sizeInCbz(noisy, "jpg"))
        }
    }
}
