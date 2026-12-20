package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.convert.TextEncoding
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Which guides the guide reader reads from a copy in UTF-8, and what they're written in. */
class GuideCopyTest {
    @get:Rule val folder = TemporaryFolder()

    private fun file(name: String, text: String, charset: String) =
        File(folder.root, name).apply { writeBytes(text.toByteArray(charset(charset))) }

    @Test
    fun `UTF-16 is known by its byte-order mark, or by the byte order that reads it as lines`() {
        val le = TEXT.toByteArray(Charsets.UTF_16LE)
        val be = TEXT.toByteArray(Charsets.UTF_16BE)
        // A letter with a zero byte of its own, as "一" has, besides those beside ASCII's letters.
        val first = "一つ目\n"

        assertEquals(TextEncoding.Utf16Le, utf16Of(LE_MARK + le))
        assertEquals(TextEncoding.Utf16Be, utf16Of(BE_MARK + be))
        assertEquals(TextEncoding.Utf16Le, utf16Of(le))
        assertEquals(TextEncoding.Utf16Be, utf16Of(be))
        assertEquals(TextEncoding.Utf16Le, utf16Of(first.toByteArray(Charsets.UTF_16LE)))
        assertEquals(TextEncoding.Utf16Be, utf16Of(first.toByteArray(Charsets.UTF_16BE)))
        // A mark says so without a zero byte.
        assertEquals(TextEncoding.Utf16Be, utf16Of(BE_MARK + "つ目".toByteArray(Charsets.UTF_16BE)))
    }

    @Test
    fun `UTF-16 without a line break so early is known by where its zero bytes are, escapes and all`() {
        // A first line longer than the first 8 KB, as a rule drawn across is.
        val long = "=".repeat(5_000) + "\nGo north.\n"
        // ANSI art, coloured with escapes.
        val ansi = "\u001B[1;33mWALKTHROUGH\u001B[0m\r\nGo north.\r\n"

        assertEquals(TextEncoding.Utf16Le, copiedFrom(file("Long.txt", long, "UTF-16LE")))
        assertEquals(TextEncoding.Utf16Be, copiedFrom(file("Long.txt", long, "UTF-16BE")))
        assertEquals(TextEncoding.Utf16Le, utf16Of("Guide".toByteArray(Charsets.UTF_16LE)))
        assertEquals(TextEncoding.Utf16Le, utf16Of(ansi.toByteArray(Charsets.UTF_16LE)))
        assertEquals(TextEncoding.Utf16Be, utf16Of(ansi.toByteArray(Charsets.UTF_16BE)))
    }

    @Test
    fun `a file with few zero bytes or none isn't UTF-16, nor is one with a nul either way`() {
        assertNull(utf16Of(TEXT.toByteArray()))
        assertNull(utf16Of(ByteArray(0)))
        // A ZIP's start, and two zero bytes after letters, which read as a nul in both byte orders.
        assertNull(utf16Of(byteArrayOf(0x50, 0x4B, 3, 4, 0x14, 0, 0, 0)))
        assertNull(utf16Of(byteArrayOf(0x50, 0x4B, 0, 0)))
        // Nor is text with a stray zero byte, which isn't text either.
        assertNull(utf16Of("Walkthrough\r\nGo north.\u0000 Then east.\r\n".toByteArray()))
    }

    @Test
    fun `Shift-JIS is known by reading best in it, and a guide in another encoding reads as it is`() {
        assertEquals(
            TextEncoding.ShiftJis,
            copiedFrom(file("Japanese.txt", JAPANESE, "windows-31j")),
        )
        assertEquals(TextEncoding.Utf16Le, copiedFrom(file("Wide.txt", JAPANESE, "UTF-16LE")))
        assertNull(copiedFrom(file("Unicode.txt", JAPANESE, "UTF-8")))
        assertNull(copiedFrom(file("Western.txt", "Café, © 2004\n", "windows-1252")))
        // DOS's box drawing is Shift-JIS's half-width kana, as Windows-1252's leaders of middle
        // dots and arrows of » and « are, "ｷｷｷ": a letter it writes in two bytes says it's
        // Shift-JIS.
        assertNull(copiedFrom(file("Dos.txt", DOS, "IBM437")))
        assertNull(
            copiedFrom(file("Leaders.txt", "Potion ··· 50\nEther ··· 150\n", "windows-1252"))
        )
        assertNull(copiedFrom(file("Arrows.txt", "»»» CHAPTER 1 «««\nGo north.\n", "windows-1252")))
        assertNull(copiedFrom(file("Plain.txt", TEXT, "US-ASCII")))
        assertNull(copiedFrom(file("Binary.txt", "PK\u0003\u0004\u0014\u0000\u0000", "ISO-8859-1")))
    }

    private companion object {
        const val TEXT = "Walkthrough\r\nGo north.\r\n"
        val LE_MARK = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
        val BE_MARK = byteArrayOf(0xFE.toByte(), 0xFF.toByte())
        val JAPANESE =
            listOf(
                    "ゲームの攻略ガイドです。第三章：沈んだ書庫",
                    "北へ進み、灯籠に火をつけよう。宝箱の中に鍵がある。",
                    "ボスは弱点の雷魔法で倒せる。経験値を稼いでから進もう。",
                )
                .joinToString("\n", postfix = "\n")
        val DOS =
            listOf(
                    "╔══════════════╗",
                    "║  WALKTHROUGH ║",
                    "╚══════════════╝",
                    "Go north, then ░░▒▒▓▓ the boss.",
                )
                .joinToString("\n", postfix = "\n")
    }
}
