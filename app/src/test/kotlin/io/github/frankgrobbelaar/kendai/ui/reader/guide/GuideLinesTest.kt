package io.github.frankgrobbelaar.kendai.ui.reader.guide

import io.github.frankgrobbelaar.kendai.books.Guide
import io.github.frankgrobbelaar.kendai.books.Guides
import io.github.frankgrobbelaar.kendai.books.LONGEST_LINE
import io.github.frankgrobbelaar.kendai.books.Opening
import io.github.frankgrobbelaar.kendai.books.SampleGuides
import io.github.frankgrobbelaar.kendai.books.hasWords
import java.io.File
import java.nio.channels.ClosedChannelException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog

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
    fun `in a guide with no line breaks, the block on the screen stays as the next is read ahead`() =
        runTest {
            // Its lines are as long as they can be: it's split every few kilobytes.
            guideOf("Unbroken", listOf("x".repeat(UNBROKEN))).use { guide ->
                val lines = GuideLines(guide)
                assertEquals(UNBROKEN / LONGEST_LINE, lines.count)

                lines.line(READ_AHEAD_AT)
                lines.readAround(READ_AHEAD_AT)

                // The next line on the screen is there, as is the block read ahead of it.
                assertNotNull(lines.kept(READ_AHEAD_AT + 1))
                assertNotNull(lines.kept(READ_AHEAD_AT + BLOCK))
            }
        }

    @Test
    fun `a block too long for the room kept for the others, as of lines of tabs, is still kept`() =
        runTest {
            guideOf("Tabs", List(BLOCK) { TAB.repeat(TABS) }).use { guide ->
                val lines = GuideLines(guide)

                lines.line(0)

                // Each tab is as wide as eight spaces.
                assertEquals(TABS * TAB_WIDTH, lines.kept(0)?.length)
                assertEquals(TABS * TAB_WIDTH, lines.kept(BLOCK - 1)?.length)
            }
        }

    @Test
    fun `once the reader reads on past a block of long lines, the room for them is let go`() =
        runTest {
            val tabs = List(BLOCK) { TAB.repeat(TABS) }
            val usual = List(USUAL_BLOCKS * BLOCK) { "x".repeat(1_000) }
            guideOf("Tabs then words", tabs + usual).use { guide ->
                val lines = GuideLines(guide)

                repeat(USUAL_BLOCKS + 1) { lines.line(it * BLOCK) }

                // The usual blocks read since have the usual room, a few megabytes: the lines of
                // tabs, and the first of them, are let go.
                assertNull(lines.kept(0))
                assertNull(lines.kept(BLOCK))
                assertNotNull(lines.kept(USUAL_BLOCKS * BLOCK))
            }
        }

    @Test
    fun `lines that can't be read show empty, and the log says only what went wrong`() = runTest {
        val guide = guideOf("Private", listOf("A line of a private guide"))
        val lines = GuideLines(guide)
        guide.close()

        assertEquals("", lines.line(0))
        val warning = ShadowLog.getLogsForTag("GuideLines").single()
        assertTrue(ClosedChannelException::class.java.name in warning.msg)
        assertNull(warning.throwable)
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

        /** How many blocks of usual lines are read after a block of lines of tabs. */
        const val USUAL_BLOCKS = 12

        /**
         * How long a guide with no line breaks is, and a line near enough the end of its block to
         * read the next ahead.
         */
        const val UNBROKEN = 3 * 1024 * 1024
        const val READ_AHEAD_AT = 416

        /** A line of so many tabs, each as wide as eight spaces. */
        const val TAB = "\t"
        const val TABS = 1_100
        const val TAB_WIDTH = 8
    }
}
