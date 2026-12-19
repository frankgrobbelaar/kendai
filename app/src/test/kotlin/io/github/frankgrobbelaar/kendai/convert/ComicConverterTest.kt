package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.books.ComicArchives
import io.github.frankgrobbelaar.kendai.cleanup.CbzDetailsWriter
import io.github.frankgrobbelaar.kendai.cleanup.NewDetails
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.Samples
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Comics in other archives converted to CBZ. Robolectric can't load libarchive's native code, so
 * the comics here are ZIPs called CBR, CB7 or CBT, as plenty of real ones are: they go through the
 * same converter, which reads any comic as kendai's reader does.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComicConverterTest {
    @get:Rule val folder = TemporaryFolder()

    private val converter = BookConverter()
    private val jpeg = byteArrayOf(-1, -40, -1, -32, 7, 7, 7)
    private val bitmap = byteArrayOf(66, 77, 0, 0, 0, 0, 0, 0)
    private val info =
        """<?xml version="1.0" encoding="ISO-8859-1"?><ComicInfo><Series>Rêverie</Series>""" +
            """<PageCount>3</PageCount><Pages><Page Image="1" Type="FrontCover"/></Pages>""" +
            "</ComicInfo>"
    private val notes = "Scanned by Nemo".toByteArray()
    private val tiff = byteArrayOf(73, 73, 42, 0, 8, 0, 0, 0)

    @Test
    fun `comics in other archives become CBZs, and a CBZ nothing`() {
        for (format in listOf(BookFormat.Cbr, BookFormat.Cb7, BookFormat.Cbt)) {
            assertEquals(listOf(BookFormat.Cbz), converter.targetsOf(format))
        }
        assertEquals(emptyList<BookFormat>(), converter.targetsOf(BookFormat.Cbz))
    }

    @Test
    fun `a comic's pages are copied as they are, in the order kendai shows them`() = runTest {
        val cbr = comic("Nemo.cbr")
        val cbz = File(folder.root, "Nemo.cbz")

        converter.convert(cbr, BookFormat.Cbz, cbz)

        ZipFile(cbz).use { zip ->
            val entries = zip.entries().toList()
            // Then the other files, as they were and where they were, but a Mac's leftovers.
            assertEquals(
                listOf(
                    "0001.png",
                    "0002.bmp",
                    "0003.jpg",
                    "Nemo/notes.nfo",
                    "Nemo/scan.tif",
                    "ComicInfo.xml",
                ),
                entries.map { it.name },
            )
            // The page list in ComicInfo.xml stays, as the pages are where they were, and its
            // bytes, whatever they're written in.
            val files =
                listOf(
                    Samples.PNG,
                    bitmap,
                    jpeg,
                    notes,
                    tiff,
                    info.toByteArray(Charsets.ISO_8859_1),
                )
            for ((entry, bytes) in entries.zip(files)) {
                assertArrayEquals(entry.name, bytes, zip.getInputStream(entry).readBytes())
            }
            // Compressed already, pictures are stored; a BMP, which isn't, is deflated, as is
            // everything else.
            assertEquals(
                listOf(ZipEntry.STORED, ZipEntry.DEFLATED, ZipEntry.STORED) +
                    List(3) { ZipEntry.DEFLATED },
                entries.map { it.method },
            )
        }
        assertFalse("What was read on the way is gone", File(cbz.path + ".pages").exists())
    }

    @Test
    fun `the CBZ is the comic's pages, one for one, whatever its archive`() = runTest {
        for (name in listOf("Nemo.cbr", "Nemo.cb7", "Nemo.cbt")) {
            val comic = comic(name)
            val cbz = File(folder.root, "$name.cbz")

            converter.convert(comic, BookFormat.Cbz, cbz)

            val before = ComicArchives.open(comic, folder.newFolder()) { true }
            val after = ComicArchives.open(cbz, folder.newFolder()) { true }
            assertEquals(before.pictures.size, after.pictures.size)
            for (page in before.pictures.indices) {
                assertArrayEquals(before.bytes(page), after.bytes(page))
            }
            assertArrayEquals(before.comicInfo, after.comicInfo)
            before.close()
            after.close()
        }
    }

    @Test
    fun `the CBZ's details can be fixed, its pages copied byte for byte`() = runTest {
        val cbz = File(folder.root, "Nemo.cbz")
        converter.convert(comic("Nemo.cbr"), BookFormat.Cbz, cbz)
        val fixed = File(folder.root, "Fixed.cbz")

        CbzDetailsWriter.write(cbz, NewDetails(title = "Slumberland"), fixed)

        ZipFile(fixed).use { zip ->
            assertTrue(
                String(zip.getInputStream(zip.getEntry("ComicInfo.xml")).readBytes())
                    .contains("<Title>Slumberland</Title>")
            )
            assertArrayEquals(Samples.PNG, zip.getInputStream(zip.getEntry("0001.png")).readBytes())
        }
    }

    @Test
    fun `a comic without pages isn't converted`() = runTest {
        val empty = zip("Empty.cbr", "notes.txt" to "Nothing here".toByteArray())
        val cbz = File(folder.root, "Empty.cbz")

        try {
            converter.convert(empty, BookFormat.Cbz, cbz)
            fail("An empty comic was converted")
        } catch (e: ConvertException) {
            assertEquals(ConvertFailure.Damaged, e.why)
        }
        assertFalse(cbz.exists())
    }

    @Test
    fun `a comic's pages are named with enough digits for them all, and at least four`() {
        val to = File(folder.root, "Long.cbz")

        CbzWriter(to, most = 12_345).use {
            it.add(byteArrayOf(1, 2, 3), "jpg")
            it.comicInfo("<ComicInfo/>")
        }

        ZipFile(to).use { zip ->
            assertEquals(
                listOf("00001.jpg", "ComicInfo.xml"),
                zip.entries().toList().map { it.name },
            )
        }
        CbzWriter(to, most = 12).use { it.add(byteArrayOf(1), "png") }
        ZipFile(to).use { zip -> assertEquals("0001.png", zip.entries().nextElement().name) }
    }

    @Test
    fun `a second file at a path a CBZ holds already is left out`() {
        val to = File(folder.root, "Twice.cbz")

        CbzWriter(to, most = 1).use { cbz ->
            cbz.extra("notes.nfo") { it.write(1) }
            cbz.extra("notes.nfo") { it.write(2) }
        }

        ZipFile(to).use { zip ->
            assertEquals(listOf("notes.nfo"), zip.entries().toList().map { it.name })
            assertArrayEquals(
                byteArrayOf(1),
                zip.getInputStream(zip.getEntry("notes.nfo")).readBytes(),
            )
        }
    }

    @Test
    fun `a comic converted to a CBZ has the same pages, as a book written in its own format does`() {
        assertTrue(samePages(BookFormat.Cbr, BookFormat.Cbz))
        assertTrue(samePages(BookFormat.Cbt, BookFormat.Cbz))
        assertTrue(samePages(BookFormat.Pdf, BookFormat.Pdf))
        assertFalse(samePages(BookFormat.Pdf, BookFormat.Epub))
        assertFalse(samePages(BookFormat.Fb2, BookFormat.Epub))
    }

    /**
     * A comic called [name], whose pages' names number them out of order, with notes, a picture
     * kendai doesn't show, a Mac's leftovers and a ComicInfo.xml in ISO 8859-1.
     */
    private fun comic(name: String): File =
        zip(
            name,
            "Nemo/page10.jpg" to jpeg,
            "Nemo/page2.png" to Samples.PNG,
            "Nemo/notes.nfo" to notes,
            "Nemo/page3.bmp" to bitmap,
            "Nemo/scan.tif" to tiff,
            "__MACOSX/Nemo/._page2.png" to byteArrayOf(9),
            "Nemo/._page3.bmp" to byteArrayOf(9),
            "ComicInfo.xml" to info.toByteArray(Charsets.ISO_8859_1),
        )

    private fun zip(name: String, vararg entries: Pair<String, ByteArray>): File {
        val file = File(folder.root, name)
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((entry, bytes) in entries) {
                zip.putNextEntry(ZipEntry(entry))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return file
    }
}
