package io.github.frankgrobbelaar.kendai.books

import java.io.File
import java.util.Locale
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// ICU, which finds the words, is Android's.
@RunWith(RobolectricTestRunner::class)
class GuideSearchTest {
    @get:Rule val folder = TemporaryFolder()

    private suspend fun guideOf(text: String): Guide {
        val file = SampleGuides.write(File(folder.root, "Guide.txt"), text)
        return (Guides(File(folder.root, "guides")).open(file.path, "guide") as Opening.Ready).book
    }

    private suspend fun Guide.search(words: String, most: Int = BookSearch.MOST_FOUND) =
        GuideSearch(this, Locale.ENGLISH).find(words, most).toList()

    @Test
    fun `each find says its section and line, and shows that line and the next`() = runTest {
        val text = SampleGuides.starfall()
        val lines = text.lines()
        guideOf(text).use { guide ->
            val found = guide.search("tide key").flatMap { it.found }

            assertEquals(listOf("WLK03", "WLK03", "WLK04", "ITM01"), found.map { it.section?.code })
            val first = found.first()
            assertEquals(lines.indexOf(" last. Inside, take the Tide Key from the"), first.line)
            assertEquals(first.line, first.endLine)
            assertEquals(24, first.column)
            assertEquals(32, first.endColumn)
            assertEquals(
                Snippet(
                    before = " last. Inside, take the ",
                    words = "Tide Key",
                    after = " from the\n chest left of the stairs before the",
                ),
                first.snippet,
            )
            // Whatever their case.
            assertEquals("TIDE KEY", found.last().snippet.words)
        }
    }

    @Test
    fun `a search through long lines says how far it's got as it goes`() = runTest {
        val hay = "hay ".repeat(1_000)
        guideOf(List(400) { hay }.joinToString(NEW_LINE) + NEW_LINE + "needle").use { guide ->
            val searched = guide.search("needle")

            assertTrue(searched.size >= 10)
            assertEquals(1, searched.sumOf { it.found.size })
        }
    }

    @Test
    fun `a find in a long line shows some five hundred letters around it, and of the next line`() =
        runTest {
            val hay = "hay ".repeat(1_000)
            val text = "hay ".repeat(500) + "needle " + "hay ".repeat(498) + NEW_LINE + hay
            guideOf(text).use { guide ->
                val snippet = guide.search("needle").flatMap { it.found }.single().snippet
                val (found, next) = (snippet.before + snippet.words + snippet.after).split(NEW_LINE)

                assertEquals("needle", snippet.words)
                assertTrue(snippet.before.startsWith("…"))
                assertTrue(found.endsWith("…") && found.length in SHOWN)
                assertTrue(next.endsWith("…") && next.length in SHOWN)
            }
        }

    @Test
    fun `a long line's find is shown cut between whole letters, emoji and all`() = runTest {
        // Each face is two of Java's chars, the cut falling between them unless it's moved.
        val faces = "😀".repeat(400)
        guideOf(faces + " needle " + faces + NEW_LINE + faces).use { guide ->
            val snippet = guide.search("needle").flatMap { it.found }.single().snippet

            assertEquals("needle", snippet.words)
            assertTrue(isWhole(snippet.before) && isWhole(snippet.after))
            assertTrue(snippet.before.startsWith("…😀") && snippet.after.endsWith("😀…"))
        }
    }

    @Test
    fun `two finds on one line are each listed, each with its own words marked`() = runTest {
        guideOf("A needle, and another needle." + NEW_LINE + "The end.").use { guide ->
            val found = guide.search("needle").flatMap { it.found }

            assertEquals(listOf(0, 0), found.map { it.line })
            assertEquals(listOf(2, 22), found.map { it.column })
            assertEquals(
                listOf(
                    Snippet("A ", "needle", ", and another needle.\nThe end."),
                    Snippet("A needle, and another ", "needle", ".\nThe end."),
                ),
                found.map { it.snippet },
            )
        }
    }

    @Test
    fun `words are found across lines, as if the lines ran on`() = runTest {
        val text = SampleGuides.starfall()
        val lines = text.lines()
        guideOf(text).use { guide ->
            val found = guide.search("stairs before the water").flatMap { it.found }.single()

            val line = lines.indexOf(" chest left of the stairs before the")
            assertEquals(line, found.line)
            assertEquals(19, found.column)
            assertEquals(line + 1, found.endLine)
            assertEquals(6, found.endColumn)
            assertEquals("stairs before the\n water", found.snippet.words)
        }
    }

    @Test
    fun `a long guide is searched a block at a time, each find found once`() = runTest {
        val lines = MutableList(2_500) { "Turn $it: hold the line." }
        lines[999] = "Then the iron"
        lines[1_000] = "key opens the gate."
        lines[2_000] = "The iron key again."
        guideOf(lines.joinToString("\n")).use { guide ->
            val searched = guide.search("iron key")

            assertEquals(listOf(999, 2_000), searched.flatMap { it.found }.map { it.line })
            assertEquals(1_000, searched.flatMap { it.found }.first().endLine)
            // How far it's got, after each block.
            assertEquals(listOf(0.4f, 0.8f, 1f), searched.map { it.done })
            assertTrue(searched.none { it.full })

            // Once it has listed as many as it may, the next find stops it, where that find is.
            val first = guide.search("iron key", most = 1)
            assertEquals(listOf(999), first.flatMap { it.found }.map { it.line })
            assertEquals(listOf(0.4f, 0.8f, 0.8f), first.map { it.done })
            assertEquals(listOf(false, false, true), first.map { it.full })
        }
    }

    @Test
    fun `the search stops once it has found as many as it lists`() = runTest {
        guideOf(SampleGuides.starfall()).use { guide ->
            val searched = guide.search("the", most = 3)

            assertEquals(3, searched.flatMap { it.found }.size)
            assertTrue(searched.last().full)
        }
    }

    @Test
    fun `an old guide's accented letters are found with or without their accents`() = runTest {
        val file =
            SampleGuides.write(
                File(folder.root, "Old.txt"),
                "Café de la Gare\nNothing here",
                charset("windows-1252"),
            )
        val guide =
            (Guides(File(folder.root, "guides")).open(file.path, "old") as Opening.Ready).book

        guide.use { old ->
            val found = old.search("cafe").flatMap { it.found }

            assertEquals(listOf("Café"), found.map { it.snippet.words })
        }
    }

    /** Whether [text] has no half of a letter outside Unicode's first plane without the other. */
    private fun isWhole(text: String): Boolean =
        text.codePoints().noneMatch { it in Char.MIN_SURROGATE.code..Char.MAX_SURROGATE.code }

    private companion object {
        const val NEW_LINE = "\n"

        /** About how many letters of a long line a find shows. */
        val SHOWN = 400..600
    }
}
