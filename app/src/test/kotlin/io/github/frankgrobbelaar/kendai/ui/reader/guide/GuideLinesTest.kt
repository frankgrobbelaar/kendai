package io.github.frankgrobbelaar.kendai.ui.reader.guide

import io.github.frankgrobbelaar.kendai.books.Guide
import io.github.frankgrobbelaar.kendai.books.Guides
import io.github.frankgrobbelaar.kendai.books.Opening
import io.github.frankgrobbelaar.kendai.books.SampleGuides
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// The lines are kept in Android's cache.
@RunWith(RobolectricTestRunner::class)
class GuideLinesTest {
    @get:Rule val folder = TemporaryFolder()

    private suspend fun guideOf(name: String, lines: List<String>): Guide {
        val file = SampleGuides.write(File(folder.root, "$name.txt"), lines.joinToString("\n"))
        return (Guides(File(folder.root, "guides")).open(file.path, name) as Opening.Ready).book
    }

    @Test
    fun `the lines kept are a few megabytes of letters, however long or short they are`() =
        runTest {
            guideOf("Long", List(LONG_BLOCKS * BLOCK) { "x".repeat(1_000) }).use { long ->
                guideOf("Short", List(SHORT_BLOCKS * BLOCK) { "Line $it" }).use { short ->
                    val longLines = GuideLines(long)
                    val shortLines = GuideLines(short)

                    repeat(LONG_BLOCKS) { longLines.line(it * BLOCK) }
                    repeat(SHORT_BLOCKS) { shortLines.line(it * BLOCK) }

                    // Long lines take room, so the first read are let go; short ones are kept.
                    assertNull(longLines.kept(0))
                    assertNotNull(longLines.kept((LONG_BLOCKS - 1) * BLOCK))
                    assertNotNull(shortLines.kept(0))
                }
            }
        }

    @Test
    fun `a line says something if it has a letter or a digit, unlike a picture drawn in symbols`() {
        assertTrue(hasWords("A"))
        assertTrue(hasWords("  1."))
        assertFalse(hasWords("+--+--+"))
        assertFalse(hasWords("  /\\_/\\  "))
    }

    private companion object {
        /** How many lines are read at once. */
        const val BLOCK = 256

        /** How many blocks of long lines, and of short ones, are read. */
        const val LONG_BLOCKS = 10
        const val SHORT_BLOCKS = 20
    }
}
