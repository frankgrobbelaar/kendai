package io.github.frankgrobbelaar.kendai.books

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.Charset
import kotlin.random.Random
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog

// Android's log, which says what went wrong keeping an index.
@RunWith(RobolectricTestRunner::class)
class GuidesTest {
    @get:Rule val folder = TemporaryFolder()

    private val cache
        get() = File(folder.root, "guides")

    private var now = 1_000_000_000L
    private val guides by lazy { Guides(cache, clock = { now }) }

    private fun write(name: String, text: String, charset: Charset = Charsets.UTF_8) =
        SampleGuides.write(File(folder.root, name), text, charset)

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
    fun `a DOS guide reads as its author drew it, boxes and all`() = runTest {
        val drawn =
            listOf(
                "╔══════════════════╗",
                "║  Pokémon Crystal ║",
                "╚══════════════════╝",
                "├─ Walkthrough ────┤",
            )
        val file =
            SampleGuides.write(
                File(folder.root, "Crystal.txt"),
                drawn.joinToString("\n", postfix = "\n"),
                charset("IBM437"),
                windows = true,
            )

        open(file).use { guide ->
            assertEquals(drawn, guide.lines(0, guide.index.lines))
            assertEquals(GuideEncoding.Dos, guide.index.encoding)
        }
    }

    @Test
    fun `a DOS guide without boxes is DOS's too, by the letters only DOS's writes`() = runTest {
        // German's ü is a byte Windows-1252 has no letter for, and Spanish's í, ó and ñ are signs
        // there, "Gu¡a".
        val guides =
            listOf(
                listOf("Lösungsweg für Zelda", "Drücke die Taste."),
                listOf("Guía en Español", "Pulse el botón."),
            )

        for ((at, written) in guides.withIndex()) {
            val file =
                SampleGuides.write(
                    File(folder.root, "Dos$at.txt"),
                    written.joinToString("\n", postfix = "\n"),
                    charset("IBM437"),
                    windows = true,
                )

            open(file).use { guide ->
                assertEquals(written, guide.lines(0, guide.index.lines))
                assertEquals(GuideEncoding.Dos, guide.index.encoding)
            }
        }
    }

    @Test
    fun `a guide's signs, leaders and no-break spaces are Windows-1252's, not DOS's or Shift-JIS's`() =
        runTest {
            val guides =
                listOf(
                    listOf(
                        "Copyright © 2004 by Ranger",
                        "Elixir ........ £29.99",
                        "Potion ········ 50",
                        "Ether  ········ 150",
                    ),
                    // Pasted from a web page: DOS's á is Windows-1252's no-break space.
                    listOf("Final\u00A0Fantasy\u00A0VII walkthrough", "Press\u00A0Start."),
                    // Which Shift-JIS reads as half-width kana alone, "ｷｷｷ".
                    listOf("Potion ··· 50", "Ether ··· 150"),
                    listOf("»»» CHAPTER 1 «««", "Go north to the cave."),
                )

            for ((at, written) in guides.withIndex()) {
                val file =
                    SampleGuides.write(
                        File(folder.root, "Shop$at.txt"),
                        written.joinToString("\n", postfix = "\n"),
                        charset("windows-1252"),
                        windows = true,
                    )

                open(file).use { guide ->
                    assertEquals(written, guide.lines(0, guide.index.lines))
                    assertEquals(GuideEncoding.Windows1252, guide.index.encoding)
                }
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
    fun `a guide whose index can't be kept opens all the same, and the log doesn't name it`() =
        runTest {
            // Where indexes are kept is a file, so none can be kept there.
            cache.writeText("Not a folder")

            open(write("Starfall.txt", SampleGuides.starfall())).use { guide ->
                assertTrue(guide.index.lines > 0)
            }

            val warning = ShadowLog.getLogsForTag("Guides").single()
            assertTrue(FileNotFoundException::class.java.name in warning.msg)
            assertFalse("starfall" in warning.msg.lowercase())
            assertNull(warning.throwable)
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
    fun `only the indexes of the guides read last are kept, and their copies`() = runTest {
        repeat(22) { n ->
            now += 1_000
            // The first and the last are in UTF-16, read from copies.
            val charset = if (n == 0 || n == 21) Charsets.UTF_16 else Charsets.UTF_8
            open(write("Guide $n.txt", "Guide $n", charset), fingerprint = "guide$n").close()
        }

        val kept = cache.list().orEmpty().toSet()

        assertEquals(21, kept.size)
        assertFalse("guide0.index" in kept)
        assertFalse("guide0.utf8" in kept)
        assertFalse("guide1.index" in kept)
        assertTrue("guide21.index" in kept)
        assertTrue("guide21.utf8" in kept)
    }

    @Test
    fun `a guide that isn't there, or isn't text, doesn't open, saying why`() = runTest {
        val binary =
            File(folder.root, "Binary.txt").apply {
                writeBytes(byteArrayOf(0x50, 0x4B, 3, 4, 0, 0))
            }

        assertEquals(
            Opening.Failed(OpenFailure.Missing),
            guides.open(File(folder.root, "Gone.txt").path, "gone"),
        )
        assertEquals(Opening.Failed(OpenFailure.Damaged), guides.open(binary.path, "binary"))
    }

    @Test
    fun `a guide in UTF-16 or Shift-JIS reads from a copy in UTF-8, and is left as it was`() =
        runTest {
            val lines = listOf("攻略ガイド\u3000第一章", "Café ✓ — Go north.")
            val text = lines.joinToString("\r\n", postfix = "\r\n")
            val written =
                mapOf(
                    // With UTF-16's byte-order mark, big-endian, and without it, little-endian.
                    write("Marked.txt", text, Charsets.UTF_16) to lines,
                    write("Unmarked.txt", text, Charsets.UTF_16LE) to lines,
                    write("Japanese.txt", JAPANESE.joinToString("\n"), charset("windows-31j")) to
                        JAPANESE,
                )

            for ((file, expected) in written) {
                val bytes = file.readBytes()
                open(file, file.name).use { guide ->
                    assertEquals(expected, guide.lines(0, guide.index.lines))
                    assertEquals(GuideEncoding.Utf8, guide.index.encoding)
                }
                assertArrayEquals(bytes, file.readBytes())
            }
        }

    @Test
    fun `a guide's copy is made the first time it's opened, and again once the guide changes`() =
        runTest {
            val file = write("Wide.txt", "First\n", Charsets.UTF_16)
            val readings = mutableListOf<Boolean>()
            suspend fun lines() =
                (guides.open(file.path, "wide", onReading = readings::add) as Opening.Ready)
                    .book
                    .use { it.lines(0, it.index.lines) }

            assertEquals(listOf("First"), lines())
            assertEquals(listOf("First"), lines())
            assertEquals(1, readings.size)
            write("Wide.txt", "Second\n", Charsets.UTF_16)
            file.setLastModified(file.lastModified() + 2_000)
            assertEquals(listOf("Second"), lines())
            assertEquals(2, readings.size)
        }

    @Test
    fun `a guide written again as it's copied, as by a download, is copied again the next time`() =
        runTest {
            val file = write("Rewritten.txt", "First guide\n", Charsets.UTF_16)
            val readings = mutableListOf<Boolean>()
            var rewritten = false
            suspend fun lines(onProgress: (Float) -> Unit = {}) =
                (guides.open(file.path, "rewritten", readings::add, onProgress) as Opening.Ready)
                    .book
                    .use { it.lines(0, it.index.lines) }

            // Written again once the copy has read all there was, so the copy is of the guide
            // before.
            val first = lines {
                if (!rewritten) {
                    rewritten = true
                    write("Rewritten.txt", "New\n", Charsets.UTF_16)
                    file.setLastModified(file.lastModified() + 2_000)
                }
            }

            assertEquals(listOf("First guide"), first)
            assertEquals(listOf("New"), lines())
            assertEquals(2, readings.size)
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
    fun `a copy whose guide was left as it was read through goes as the next guide's index is kept`() =
        runTest {
            val wide = write("Wide.txt", SampleGuides.starfall(LONG_TURNS), Charsets.UTF_16)
            lateinit var opening: Job
            opening = launch {
                // Left once its copy is made, as it's read through for its lines.
                guides.open(wide.path, "wide") { now -> if (now > 0.6f) opening.cancel() }
            }
            opening.join()
            assertTrue(File(cache, "wide.utf8").isFile)

            open(write("Next.txt", "The next guide."), fingerprint = "next").close()

            assertEquals(setOf("next.index"), cache.list().orEmpty().toSet())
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
        fun index(
            starts: IntArray,
            sections: List<GuideSection> = emptyList(),
            length: Long = 12,
            splits: IntArray = IntArray(0),
        ) =
            GuideIndex(
                length = length,
                modified = 0,
                encoding = GuideEncoding.Utf8,
                starts = starts,
                columns = 20,
                sections = sections,
                sectionsFrom = SectionsFrom.None,
                headings = IntArray(0),
                splits = splits,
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
        // Nor does the first line go on from one before it, nor one past the last.
        val split = read(bytesOf(index(intArrayOf(0, 4, 12), splits = intArrayOf(1))))
        assertTrue(split.continues(1))
        assertFalse(split.continues(0))
        assertThrows(IOException::class.java) {
            read(bytesOf(index(intArrayOf(0, 4, 12), splits = intArrayOf(0))))
        }
        assertThrows(IOException::class.java) {
            read(bytesOf(index(intArrayOf(0, 4, 12), splits = intArrayOf(2))))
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

    @Test
    fun `the index of any guide, however its lines are written, is read back as it was made`() {
        val random = Random(FUZZ_SEED)
        repeat(FUZZ_GUIDES) { turn ->
            val file = File(folder.root, "Fuzz $turn.txt").apply { writeBytes(fuzzGuide(random)) }
            val made = indexed(file)
            val bytes =
                ByteArrayOutputStream().also { DataOutputStream(it).use(made::write) }.toByteArray()

            val read =
                DataInputStream(ByteArrayInputStream(bytes)).use {
                    GuideIndex.read(it, file.length(), file.lastModified())
                }

            assertEquals(made.lines, read.lines)
            assertTrue((0..made.lines).all { made.startOf(it) == read.startOf(it) })
            assertEquals(made.encoding, read.encoding)
            assertEquals(made.columns, read.columns)
            assertEquals(made.sections, read.sections)
            assertEquals(made.sectionsFrom, read.sectionsFrom)
            assertTrue((0 until made.lines).all { made.isHeading(it) == read.isHeading(it) })
            assertTrue((0 until made.lines).all { made.continues(it) == read.continues(it) })
        }
    }

    /**
     * A guide of [random] lines, of the kinds guides have, long and short, in UTF-8 or not, each
     * ended as Unix, Windows or the old Mac end them, or run on into the next.
     */
    private fun fuzzGuide(random: Random): ByteArray {
        val guide = ByteArrayOutputStream()
        if (random.nextInt(BOM_ONE_IN) == 0) guide.write(UTF8_BOM_BYTES)
        // A letter first, so it's never taken for UTF-16.
        guide.write('A'.code)
        repeat(random.nextInt(FUZZ_LINES)) {
            guide.write(fuzzLine(random))
            guide.write(ENDINGS.random(random).toByteArray())
        }
        return guide.toByteArray()
    }

    private fun fuzzLine(random: Random): ByteArray =
        when (random.nextInt(FUZZ_KINDS)) {
            0 -> ByteArray(0)
            1 -> "=".repeat(random.nextInt(1, WIDEST)).toByteArray()
            2 -> "[WLK${random.nextInt(10, 100)}] CHAPTER ${random.nextInt(10)}".toByteArray()
            3 -> "THE SUNKEN ARCHIVE".toByteArray()
            4 -> ("\t".repeat(random.nextInt(1, 20)) + "Turn left.").toByteArray()
            // Windows-1252's letters, or bytes that aren't UTF-8.
            5 -> ByteArray(random.nextInt(1, WIDEST)) { random.nextInt(0x80, 0x100).toByte() }
            // Letters of two, three and four bytes, past where a line is split.
            6 -> "Café 😀 ü".repeat(random.nextInt(1, LONGEST_LINE / 4)).toByteArray()
            else ->
                ByteArray(random.nextInt(1, LONGEST_LINE * 3)) {
                    FUZZ_BYTES[random.nextInt(FUZZ_BYTES.size)]
                }
        }

    private companion object {
        /** A guide long enough to take a while to read through. */
        const val LONG_TURNS = 16_000

        /** A Japanese guide's lines, as Shift-JIS writes them. */
        val JAPANESE =
            listOf(
                "ゲームの攻略ガイドです。第三章：沈んだ書庫",
                "北へ進み、灯籠に火をつけよう。宝箱の中に鍵がある。",
                "ボスは弱点の雷魔法で倒せる。経験値を稼いでから進もう。",
            )

        /** How many guides are made up, of up to how many lines, of how many kinds. */
        const val FUZZ_SEED = 1_337
        const val FUZZ_GUIDES = 100
        const val FUZZ_LINES = 60
        const val FUZZ_KINDS = 8

        /** One in so many made-up guides starts with UTF-8's byte-order mark. */
        const val BOM_ONE_IN = 4
        val UTF8_BOM_BYTES = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

        val ENDINGS = listOf("\n", "\r\n", "\r", "")

        /** Any byte but a nul, which says a file isn't text, and line breaks. */
        val FUZZ_BYTES =
            (1..0xFF).filter { it != '\n'.code && it != '\r'.code }.map(Int::toByte).toByteArray()

        /**
         * Where an index says how many line starts follow: after its mark, version, length, time
         * and encoding.
         */
        const val STARTS_COUNT_AT = 4 + 4 + 8 + 8 + 1
    }
}
