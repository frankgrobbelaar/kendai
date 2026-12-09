package io.github.frankgrobbelaar.kendai.books

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GuidesTest {
    @get:Rule val folder = TemporaryFolder()

    private val cache
        get() = File(folder.root, "guides")

    private var now = 1_000_000_000L
    private val guides by lazy { Guides(cache, clock = { now }) }

    private fun write(name: String, text: String) =
        SampleGuides.write(File(folder.root, name), text)

    private suspend fun open(file: File, fingerprint: String = "starfall"): Guide =
        (guides.open(file.path, fingerprint) as Opening.Ready).book

    private fun keptIndex(fingerprint: String = "starfall"): GuideIndex =
        DataInputStream(File(cache, "$fingerprint.index").inputStream()).use(GuideIndex::read)

    @Test
    fun `a guide opens with all its lines, each read from the file as it's wanted`() = runTest {
        val text = SampleGuides.starfall()
        open(write("Starfall.txt", text)).use { guide ->
            val lines = text.lines()

            assertEquals(lines.size, guide.index.lines)
            assertEquals(lines, guide.lines(0, guide.index.lines))
            assertEquals(lines.subList(30, 35), guide.lines(30, 35))
            assertEquals(GuideEncoding.Utf8, guide.index.encoding)
            assertEquals(80, guide.index.columns)
        }
    }

    @Test
    fun `an old guide reads as its author wrote it, Windows line breaks and letters and all`() =
        runTest {
            val file =
                SampleGuides.write(
                    File(folder.root, "Café.txt"),
                    "Café guide\nNaïve tips\n",
                    charset("windows-1252"),
                    windows = true,
                )

            open(file).use { guide ->
                assertEquals(listOf("Café guide", "Naïve tips"), guide.lines(0, guide.index.lines))
                assertEquals(GuideEncoding.Windows1252, guide.index.encoding)
            }
        }

    @Test
    fun `its index is kept, so it opens at once the next time`() = runTest {
        val file = write("Starfall.txt", SampleGuides.starfall())
        val index = open(file).use { it.index }

        val kept = keptIndex()
        assertEquals(index.lines, kept.lines)
        assertEquals((0 until index.lines).map(index::endOf), (0 until kept.lines).map(kept::endOf))
        assertEquals(index.sections, kept.sections)
        assertEquals(SectionsFrom.Codes, kept.sectionsFrom)
        assertEquals(index.columns, kept.columns)
        assertEquals(index.encoding, kept.encoding)
        assertTrue((0 until index.lines).all { index.isHeading(it) == kept.isHeading(it) })
        open(file).use { assertEquals(index.sections, it.index.sections) }
    }

    @Test
    fun `a guide changed since is read through again`() = runTest {
        val file = write("Notes.txt", "one\ntwo")
        open(file, "notes").close()

        file.writeText("one\ntwo\nthree")
        file.setLastModified(file.lastModified() + 60_000)

        open(file, "notes").use { assertEquals(3, it.index.lines) }
        assertEquals(3, keptIndex("notes").lines)
    }

    @Test
    fun `a damaged kept index is made again`() = runTest {
        val file = write("Starfall.txt", SampleGuides.starfall())
        val lines = open(file).use { it.index.lines }

        File(cache, "starfall.index").writeText("Not an index at all")

        open(file).use { assertEquals(lines, it.index.lines) }
        assertEquals(lines, keptIndex().lines)
    }

    @Test
    fun `only the indexes of the guides read last are kept`() = runTest {
        repeat(22) { n ->
            now += 1_000
            open(write("Guide $n.txt", "Guide $n"), fingerprint = "guide$n").close()
        }

        val kept = cache.list().orEmpty().toSet()

        assertEquals(20, kept.size)
        assertFalse("guide0.index" in kept)
        assertFalse("guide1.index" in kept)
        assertTrue("guide21.index" in kept)
    }

    @Test
    fun `a guide that isn't there, isn't text, or is UTF-16 doesn't open, saying why`() = runTest {
        val binary =
            File(folder.root, "Binary.txt").apply {
                writeBytes(byteArrayOf(0x50, 0x4B, 3, 4, 0, 0))
            }
        val wide =
            File(folder.root, "Wide.txt").apply {
                writeBytes(
                    byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
                        "Guide".toByteArray(Charsets.UTF_16LE)
                )
            }

        assertEquals(
            Opening.Failed(OpenFailure.Missing),
            guides.open(File(folder.root, "Gone.txt").path, "gone"),
        )
        assertEquals(Opening.Failed(OpenFailure.Damaged), guides.open(binary.path, "binary"))
        assertEquals(Opening.Failed(OpenFailure.NotYet), guides.open(wide.path, "wide"))
    }

    @Test
    fun `an index that's damaged, or isn't one, isn't read`() {
        fun bytesOf(index: GuideIndex) =
            ByteArrayOutputStream().also { DataOutputStream(it).use(index::write) }.toByteArray()
        fun read(bytes: ByteArray) =
            DataInputStream(ByteArrayInputStream(bytes)).use(GuideIndex::read)
        fun index(starts: IntArray, sections: List<GuideSection> = emptyList()) =
            GuideIndex(
                length = 12,
                modified = 0,
                encoding = GuideEncoding.Utf8,
                starts = starts,
                columns = 20,
                sections = sections,
                sectionsFrom = SectionsFrom.None,
                headings = IntArray(0),
            )
        val good = bytesOf(index(intArrayOf(0, 4, 12)))

        assertEquals(2, read(good).lines)
        assertThrows(IOException::class.java) { read(good.copyOf(good.size - 2)) }
        assertThrows(IOException::class.java) { read("Not an index".toByteArray()) }
        // Lines out of order, or past the file's end, or sections past its last line.
        assertThrows(IOException::class.java) { read(bytesOf(index(intArrayOf(0, 8, 4)))) }
        assertThrows(IOException::class.java) { read(bytesOf(index(intArrayOf(0, 4, 40)))) }
        assertThrows(IOException::class.java) {
            read(bytesOf(index(intArrayOf(0, 4, 12), listOf(GuideSection(5, null, "Late")))))
        }
    }
}
