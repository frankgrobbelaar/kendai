package io.github.frankgrobbelaar.kendai.convert

import java.io.File
import java.nio.charset.Charset
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Guides written in older encodings written again in UTF-8. */
@RunWith(RobolectricTestRunner::class)
class TextRecoderTest {
    @get:Rule val folder = TemporaryFolder()

    private val converter = BookConverter()

    @Test
    fun `a guide's letters are written in UTF-8, its lines ending as they did`() = runTest {
        // Lines ended as on Windows, on Unix and on old Macs.
        val text = windowsLines("ゲームの攻略") + unixLines("第一章") + "北へ進む\r" + windowsLines("宝箱")
        val guide = guide("Walkthrough.txt", text.toByteArray(Charset.forName("windows-31j")))
        val to = File(folder.root, "Walkthrough (UTF-8).txt")
        val reports = mutableListOf<Float>()

        converter.recode(guide, TextEncoding.ShiftJis, to) { reports += it }

        assertArrayEquals(text.toByteArray(Charsets.UTF_8), to.readBytes())
        assertEquals(1f, reports.last())
    }

    @Test
    fun `DOS's box drawing is written as the same boxes`() = runTest {
        val art = windowsLines("╔════╗", "║ ░▒ ║", "╚════╝")
        val guide = guide("Art.txt", art.toByteArray(Charset.forName("IBM437")))
        val to = File(folder.root, "Art (UTF-8).txt")

        converter.recode(guide, TextEncoding.Dos, to)

        assertEquals(art, to.readText())
    }

    @Test
    fun `UTF-16's byte-order mark is left out`() = runTest {
        val text = "Привет\r\nмир\r\n"
        val marked = byteArrayOf(-1, -2) + text.toByteArray(Charsets.UTF_16LE)
        val to = File(folder.root, "Hello (UTF-8).txt")

        converter.recode(guide("Hello.txt", marked), TextEncoding.Utf16Le, to)

        assertArrayEquals(text.toByteArray(Charsets.UTF_8), to.readBytes())
    }

    @Test
    fun `a byte the encoding has no letter for is written as a replacement`() = runTest {
        // 0xFF starts no letter in Korean's code pages.
        val guide = guide("Odd.txt", byteArrayOf(0x41, -1, 0x42, 0x0A))
        val to = File(folder.root, "Odd (UTF-8).txt")

        converter.recode(guide, TextEncoding.EucKr, to)

        assertEquals("A\uFFFDB\n", to.readText())
    }

    @Test
    fun `a guide mostly in UTF-8 keeps its UTF-8, and its stray bytes are mended`() = runTest {
        val bytes = "Café, it".toByteArray() + byteArrayOf(-110) + "s here.\u0000\r\n".toByteArray()
        val to = File(folder.root, "Notes (UTF-8).txt")

        converter.recode(guide("Notes.txt", bytes), TextEncoding.Utf8, to)

        assertArrayEquals("Café, it’s here.\u0000\r\n".toByteArray(), to.readBytes())
    }

    @Test
    fun `letters and line ends split between reads are written whole`() = runTest {
        // Shift-JIS's two bytes, GB18030's four, a letter that's two in UTF-16, and CR LF, each
        // split where the bytes are read up to, 8 KB at a time, and where the letters are, 64 KB.
        val ends =
            listOf(
                TextEncoding.ShiftJis to "ゲーム\r\n",
                TextEncoding.Gb18030 to "𠀋攻略\r\n",
                TextEncoding.Utf16Le to "𠀋\r\n",
            )
        for ((encoding, end) in ends) {
            for (read in listOf(8 * 1024, 64 * 1024)) {
                for (short in 1..4) {
                    val text = "a".repeat(read - short) + end
                    val guide = guide("Split.txt", text.toByteArray(encoding.charset))
                    val to = File(folder.root, "Split (UTF-8).txt")

                    converter.recode(guide, encoding, to)

                    assertEquals("$encoding, $read - $short", text, to.readText())
                    to.delete()
                }
            }
        }
    }

    @Test
    fun `a guide that's gone is missing, and nothing is written`() = runTest {
        val to = File(folder.root, "Gone (UTF-8).txt")

        try {
            converter.recode(File(folder.root, "Gone.txt"), TextEncoding.ShiftJis, to)
            fail("A guide that isn't there was converted")
        } catch (e: ConvertException) {
            assertEquals(ConvertFailure.Missing, e.why)
        }
        assertFalse(to.exists())
    }

    private fun guide(name: String, bytes: ByteArray) =
        File(folder.root, name).apply { writeBytes(bytes) }
}
