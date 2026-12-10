package io.github.frankgrobbelaar.kendai.books

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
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

    private fun keptIndex(file: File, fingerprint: String = "starfall"): GuideIndex =
        DataInputStream(File(cache, "$fingerprint.index").inputStream()).use {
            GuideIndex.read(it, file.length(), file.lastModified())
        }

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

        val kept = keptIndex(file)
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
        assertEquals(3, keptIndex(file, "notes").lines)
    }

    @Test
    fun `a damaged kept index is made again`() = runTest {
        val file = write("Starfall.txt", SampleGuides.starfall())
        val lines = open(file).use { it.index.lines }

        File(cache, "starfall.index").writeText("Not an index at all")

        open(file).use { assertEquals(lines, it.index.lines) }
        assertEquals(lines, keptIndex(file).lines)
    }

    @Test
    fun `a kept index that makes the whole guide one line is deleted, and the guide read again`() =
        runTest {
            val file = write("Starfall.txt", SampleGuides.starfall())
            val lines = open(file).use { it.index.lines }
            val kept = File(cache, "starfall.index")
            val forged =
                GuideIndex(
                    length = file.length(),
                    modified = file.lastModified(),
                    encoding = GuideEncoding.Utf8,
                    starts = intArrayOf(0, file.length().toInt()),
                    columns = 80,
                    sections = emptyList(),
                    sectionsFrom = SectionsFrom.None,
                    headings = IntArray(0),
                )
            fun forge() = DataOutputStream(kept.outputStream()).use(forged::write)

            forge()
            // Read through again, it's too long for a kendai of little memory, which keeps nothing.
            assertEquals(
                Opening.Failed(OpenFailure.TooBig),
                Guides(cache, mostLines = 10).open(file.path, "starfall"),
            )
            assertFalse(kept.exists())
            forge()
            open(file).use { assertEquals(lines, it.index.lines) }
        }

    @Test
    fun `a guide of long lines says how far it has read all the way through`() = runTest {
        val file = write("Long lines.txt", List(1_000) { "hay ".repeat(1_000) }.joinToString("\n"))
        val done = mutableListOf<Float>()

        guides.open(file.path, "long lines", onProgress = done::add).let {
            (it as Opening.Ready).book.close()
        }

        assertTrue(done.last() > 0.75f)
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
    fun `a guide says how far it has read as it's first read through, and the next time opens at once`() =
        runTest {
            val file = write("Long.txt", SampleGuides.starfall(LONG_TURNS))
            val first = mutableListOf<Float>()

            guides.open(file.path, "long", onProgress = first::add).let {
                (it as Opening.Ready).book.close()
            }

            assertTrue(first.size >= 10)
            assertTrue(first.all { it > 0f && it < 1f })
            assertEquals(first.sorted(), first)
            val again = mutableListOf<Float>()
            guides.open(file.path, "long", onProgress = again::add).let {
                (it as Opening.Ready).book.close()
            }
            assertTrue(again.isEmpty())
        }

    @Test
    fun `a guide left while it's first read through stops being read, and keeps nothing`() =
        runTest {
            val file = write("Long.txt", SampleGuides.starfall(LONG_TURNS))
            val done = mutableListOf<Float>()
            lateinit var opening: Job

            opening = launch {
                guides.open(file.path, "long") { now ->
                    done += now
                    if (now > 0.1f) opening.cancel()
                }
            }
            opening.join()

            assertTrue(opening.isCancelled)
            assertTrue(done.last() < 0.2f)
            assertFalse(File(cache, "long.index").exists())
        }

    @Test
    fun `a guide of more lines than kendai can keep track of doesn't open, saying it's too big`() =
        runTest {
            val few = Guides(cache, mostLines = 100)
            val most = write("Most.txt", buildString { repeat(100) { appendLine("Line $it") } })
            val more = write("More.txt", buildString { repeat(101) { appendLine("Line $it") } })

            (few.open(most.path, "most") as Opening.Ready).book.close()
            assertEquals(Opening.Failed(OpenFailure.TooBig), few.open(more.path, "more"))
        }

    @Test
    fun `an index that's damaged, or isn't one, isn't read`() {
        fun bytesOf(index: GuideIndex) =
            ByteArrayOutputStream().also { DataOutputStream(it).use(index::write) }.toByteArray()
        fun read(bytes: ByteArray, length: Long = 12, modified: Long = 0) =
            DataInputStream(ByteArrayInputStream(bytes)).use {
                GuideIndex.read(it, length, modified)
            }
        fun readLongest(bytes: ByteArray, length: Long) = read(bytes, length).lines
        fun index(starts: IntArray, sections: List<GuideSection> = emptyList(), length: Long = 12) =
            GuideIndex(
                length = length,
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
        // A byte-order mark is three bytes at most, and no line is longer than kendai splits them.
        val longest = LONGEST_LINE + 5
        assertThrows(IOException::class.java) { read(bytesOf(index(intArrayOf(4, 8, 12)))) }
        assertEquals(
            1,
            readLongest(
                bytesOf(index(intArrayOf(3, 3 + longest), length = 3L + longest)),
                3L + longest,
            ),
        )
        assertThrows(IOException::class.java) {
            readLongest(
                bytesOf(index(intArrayOf(0, longest + 1), length = longest + 1L)),
                longest + 1L,
            )
        }
        // An index of the guide as it was, before it changed, isn't read at all.
        assertThrows(IOException::class.java) { read(good, length = 13) }
        assertThrows(IOException::class.java) { read(good, modified = 1) }
        // Nor one that says more lines follow than it has bytes for, however long the guide.
        val huge = 3_000_000_000L
        val counted = bytesOf(index(intArrayOf(0, 4, 12), length = huge))
        ByteBuffer.wrap(counted).putInt(STARTS_COUNT_AT, Int.MAX_VALUE - 8)
        assertThrows(IOException::class.java) { read(counted, length = huge) }
    }

    private companion object {
        /** A guide long enough to take a while to read through. */
        const val LONG_TURNS = 16_000

        /**
         * Where an index says how many line starts follow: after its mark, version, length, time
         * and encoding.
         */
        const val STARTS_COUNT_AT = 4 + 4 + 8 + 8 + 1
    }
}
