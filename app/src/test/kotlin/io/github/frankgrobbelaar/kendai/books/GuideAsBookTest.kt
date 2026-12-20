package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.convert.BookConverter
import io.github.frankgrobbelaar.kendai.convert.ConvertedBooks
import io.github.frankgrobbelaar.kendai.convert.MAX_DOCUMENT_BYTES
import java.io.File
import java.nio.charset.Charset
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** A plain-text guide read as a book: its words read as Markdown's are, as an EPUB. */
@RunWith(RobolectricTestRunner::class)
class GuideAsBookTest {
    @get:Rule val folder = TemporaryFolder()

    private val guides by lazy { folder.newFolder("guides") }

    private val opener by lazy {
        BookOpener(
            RuntimeEnvironment.getApplication(),
            converted = ConvertedBooks(folder.newFolder("converted"), BookConverter()),
            guides = Guides(guides),
        )
    }

    private fun guide(name: String, text: String, charset: Charset = Charsets.UTF_8) =
        SampleGuides.write(File(folder.root, name), text, charset)

    /** The book the guide in [file] reads as: its title, and each of its chapters' pages. */
    private suspend fun bookOf(file: File): Pair<String?, List<String>> {
        val publication = (opener.openAsBook(file.path) as Opening.Ready).book
        return try {
            publication.metadata.title to
                publication.readingOrder.map { link ->
                    String(checkNotNull(checkNotNull(publication.get(link)).read().getOrNull()))
                }
        } finally {
            publication.close()
        }
    }

    @Test
    fun `a guide reads as a book of its paragraphs, flowing, called after its file`() = runTest {
        val (title, chapters) = bookOf(guide("Fox_tales.txt", TALE))

        assertEquals("Fox tales", title)
        val page = chapters.single()
        assertTrue(page, Regex("""<p>Once upon a time, a fox\s+lived by the river\.</p>""") in page)
        assertTrue(page, Regex("""<p>Every morning it drank\s+from the cold water\.</p>""") in page)
    }

    @Test
    fun `a guide reads as a book in the guide reader's encoding, from its copy if it has one`() =
        runTest {
            val japanese = guide("Japanese.txt", JAPANESE, charset("windows-31j"))
            val drawn = guide("Crystal.txt", DRAWN, charset("IBM437"))

            val fromCopy = bookOf(japanese).second.single()
            val dos = bookOf(drawn).second.single()

            assertTrue(fromCopy, "北へ進み、灯籠に火をつけよう。" in fromCopy)
            assertTrue(dos, "╔══════════════════╗" in dos)
            assertFalse(dos, "ÍÍÍ" in dos)
        }

    @Test
    fun `a guide read as a book before opens as the book kept, without being read through again`() =
        runTest {
            val file = guide("Fox_tales.txt", TALE)
            bookOf(file)
            // As when its index has been let go, which reading it through would make again.
            guides.listFiles().orEmpty().forEach { it.delete() }

            assertEquals("Fox tales", bookOf(file).first)
            assertEquals(emptyList<String>(), guides.list().orEmpty().toList())
        }

    @Test
    fun `a guide read as a book says how far it's got, read through first, then converted`() =
        runTest {
            val file = guide("Starfall.txt", SampleGuides.starfall(2_000))
            val done = mutableListOf<Float>()

            (opener.openAsBook(file.path, progress = done::add) as Opening.Ready).book.close()

            // Reading it through takes the first third.
            assertTrue(done.any { it > 0f && it < 1f / 3 })
            assertEquals(done.sorted(), done)
            assertEquals(1f, done.last())
        }

    @Test
    fun `a guide too big to read as a book says so before it's read through`() = runTest {
        val huge = ByteArray(MAX_DOCUMENT_BYTES + 1) { if (it % 64 == 63) 0x0A else 0x61 }
        val file = File(folder.root, "Huge.txt").apply { writeBytes(huge) }

        assertEquals(Opening.Failed(OpenFailure.TooBig), opener.openAsBook(file.path))
        assertEquals(emptyList<String>(), guides.list().orEmpty().toList())
    }

    @Test
    fun `a guide that's gone, or isn't text, doesn't open as a book`() = runTest {
        val save = File(folder.root, "Save.txt").apply { writeBytes(byteArrayOf(1, 0, 2, 0, 0, 3)) }

        assertEquals(Opening.Failed(OpenFailure.Damaged), opener.openAsBook(save.path))
        assertEquals(
            Opening.Failed(OpenFailure.Missing),
            opener.openAsBook(File(folder.root, "Gone.txt").path),
        )
    }

    private companion object {
        val TALE =
            """
            Once upon a time, a fox
            lived by the river.

            Every morning it drank
            from the cold water.
            """
                .trimIndent()

        val JAPANESE =
            listOf(
                    "ゲームの攻略ガイドです。第三章：沈んだ書庫",
                    "北へ進み、灯籠に火をつけよう。宝箱の中に鍵がある。",
                    "ボスは弱点の雷魔法で倒せる。経験値を稼いでから進もう。",
                )
                .joinToString("\n")

        val DRAWN =
            listOf(
                    "╔══════════════════╗",
                    "║  Pokémon Crystal ║",
                    "╚══════════════════╝",
                    "├─ Walkthrough ────┤",
                )
                .joinToString("\r\n", postfix = "\r\n")
    }
}
