@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.speech

import io.github.frankgrobbelaar.kendai.books.Guide
import io.github.frankgrobbelaar.kendai.books.Guides
import io.github.frankgrobbelaar.kendai.books.Opening
import io.github.frankgrobbelaar.kendai.books.SampleGuides
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.html.cssSelector
import org.readium.r2.shared.publication.services.content.Content
import org.readium.r2.shared.publication.services.content.TextContentTokenizer
import org.readium.r2.shared.publication.services.content.content
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.readium.r2.shared.util.tokenizer.TextUnit
import org.robolectric.RobolectricTestRunner

// Readium's URLs are Android's.
@RunWith(RobolectricTestRunner::class)
class SpokenGuideTest {
    @get:Rule val folder = TemporaryFolder()

    private val guides by lazy { Guides(File(folder.root, "guides")) }
    private val opened = mutableListOf<Guide>()

    @After
    fun closeGuides() {
        opened.forEach(Guide::close)
    }

    /** A guide of [lines], closed once the test is done. */
    private suspend fun guideOf(lines: List<String>): Guide {
        val name = "Guide ${opened.size + 1}"
        val file = SampleGuides.write(File(folder.root, "$name.txt"), lines.joinToString("\n"))
        return (guides.open(file.path, name) as Opening.Ready).book.also(opened::add)
    }

    private suspend fun spokenOf(lines: List<String>) = SpokenGuide(guideOf(lines), "A guide")

    /**
     * A guide of [lines] as read aloud, its lines read through [read], which hears the first line
     * of each part read, and can keep it waiting.
     */
    private suspend fun spokenOf(lines: List<String>, read: suspend (Int) -> Unit): SpokenGuide {
        val guide = guideOf(lines)
        return SpokenGuide(guide.index, "A guide") { from, to ->
            read(from)
            guide.lines(from, to)
        }
    }

    /**
     * The sentences Readium's speech reader reads in [spoken] from [start], as it reads them: the
     * content of the guide's publication, split into sentences.
     */
    private suspend fun sentencesFrom(spoken: SpokenGuide, start: Locator): List<Locator> {
        val content = checkNotNull(spoken.publication.content(start)).iterator()
        val sentences = TextContentTokenizer(language = null, unit = TextUnit.Sentence)
        return buildList {
            while (content.hasNext()) {
                for (element in sentences.tokenize(content.next())) {
                    (element as? Content.TextElement)?.segments?.forEach { add(it.locator) }
                }
            }
        }
    }

    /** The sentences read in [spoken] from the top of line [from], if there's any to read. */
    private suspend fun sentencesOf(spoken: SpokenGuide, from: Int = 0): List<Locator> =
        spoken.startAt(from)?.let { sentencesFrom(spoken, spoken.readFrom(it)) }.orEmpty()

    /** What's read aloud of [spoken], from the top of line [from]. */
    private suspend fun said(spoken: SpokenGuide, from: Int = 0): List<String?> =
        sentencesOf(spoken, from).map { it.text.highlight }

    /** Waits for [done], which work in the background makes true. */
    private fun soon(done: () -> Boolean) {
        repeat(SOON_TRIES) {
            if (done()) return
            Thread.sleep(SOON_PAUSE_MILLIS)
        }
        throw AssertionError("It never happened")
    }

    @Test
    fun `a guide is read in parts of XHTML, under its title`() = runTest {
        val spoken = spokenOf(listOf("Some text."))

        val parts = spoken.publication.readingOrder

        assertEquals(listOf("part-1.xhtml"), parts.map { it.url().toString() })
        assertEquals(MediaType.XHTML, parts.single().mediaType)
        assertEquals("A guide", spoken.publication.metadata.title)
    }

    @Test
    fun `sentences run on across a guide's lines, and lines without words aren't read`() = runTest {
        assertEquals(
            listOf(
                "RIVERWOOD - A COMPLETE WALKTHROUGH",
                "The river runs past the mill, and the miller sells fresh bread to anyone " +
                    "who knocks twice.",
                "Knock once and he sends you away.",
                "The ferry leaves from the south bank at dawn, and the ferryman takes one " +
                    "coin from each traveller and Old Tom's dog for nothing.",
                // A table is read a row at a time, its columns' gaps as spaces.
                "Item Price Where to find it",
                "Bread 2 coins At the mill, from the miller himself",
                "Fish 5 coins At the ferry, from the ferryman's wife",
            ),
            said(spokenOf(RIVERWOOD)),
        )
    }

    @Test
    fun `each sentence read is found where it is in the guide, through its full stop`() = runTest {
        val spoken = spokenOf(RIVERWOOD)

        val found = sentencesOf(spoken).map { spoken.sentenceOn(it) }

        assertEquals(
            listOf(
                GuideSentence(line = 1, column = 24, endLine = 1, endColumn = 58),
                GuideSentence(line = 4, column = 0, endLine = 5, endColumn = 13),
                GuideSentence(line = 5, column = 14, endLine = 5, endColumn = 47),
                GuideSentence(line = 5, column = 48, endLine = 7, endColumn = 26),
                GuideSentence(line = 13, column = 0, endLine = 13, endColumn = 47),
                GuideSentence(line = 14, column = 0, endLine = 14, endColumn = 67),
                GuideSentence(line = 15, column = 0, endLine = 15, endColumn = 69),
            ),
            found,
        )
    }

    @Test
    fun `a sentence runs on to a line in lower case, and across a narrow paragraph's lines`() =
        runTest {
            val rule = "=".repeat(80)
            val spoken =
                spokenOf(
                    listOf(
                        rule,
                        rule,
                        rule,
                        "Light the lamp, then",
                        "wait for the tide to turn.",
                        "",
                        // Wrapped narrower than the rest of the guide.
                        " From the docks, head north past the",
                        " Lantern Posts. The archive door opens",
                        " only once all three are lit.",
                        "",
                        // Short lines are each their own, as a list's are.
                        "Bring:",
                        "Rope",
                        "Lamp oil",
                        "Two keys",
                    )
                )

            assertEquals(
                listOf(
                    "Light the lamp, then wait for the tide to turn.",
                    "From the docks, head north past the Lantern Posts.",
                    "The archive door opens only once all three are lit.",
                    "Bring:",
                    "Rope",
                    "Lamp oil",
                    "Two keys",
                ),
                said(spoken),
            )
        }

    @Test
    fun `the contents are read a line at a time`() = runTest {
        val spoken =
            spokenOf(
                listOf(
                    "TABLE OF CONTENTS",
                    "  [MIL01] The mill",
                    "  [FER01] The ferry",
                    "",
                    "  The mill .......................................................... 4",
                    "  The ferry ......................................................... 9",
                    "  The ford                                                           12",
                    "  The tower                                                          15",
                )
            )

        val found = sentencesOf(spoken).map { checkNotNull(spoken.sentenceOn(it)) }

        assertEquals(
            listOf("TABLE OF CONTENTS", "[MIL01] The mill", "[FER01] The ferry"),
            said(spoken).take(3),
        )
        assertTrue(found.all { it.line == it.endLine })
        assertEquals((0..7).toList() - 3, found.map { it.line }.distinct())
    }

    @Test
    fun `a guide without line breaks is read in sentences that run on across its chunks`() =
        runTest {
            // Its lines are chunks of 4 KB or so, and a sentence can run on from one to the next.
            val sentences =
                List(250) {
                    "This is sentence ${it + 1} of a guide that has no line breaks at all."
                }
            val spoken = spokenOf(listOf(sentences.joinToString(" ")))

            val read = sentencesOf(spoken)

            assertEquals(sentences, read.map { it.text.highlight })
            assertTrue(
                read.map { checkNotNull(spoken.sentenceOn(it)) }.any { it.endLine > it.line }
            )
        }

    @Test
    fun `a sentence too long to say at once is read in pieces, broken between words`() = runTest {
        val words = (1..300).joinToString(" ") { "word$it" }
        val spoken = spokenOf(listOf(words))

        val pieces = said(spoken).map(::checkNotNull)

        assertTrue(pieces.size > 1)
        assertTrue(pieces.all { it.length <= 500 })
        assertEquals(words, pieces.joinToString(" "))
    }

    @Test
    fun `a guide's text is read as it's written, whatever its letters`() = runTest {
        val spoken =
            spokenOf(
                listOf(
                    "Fish & chips cost <2 coins> at \"The Anchor\" (R&amp;D).",
                    "",
                    "The light­house keep​ers sing.",
                )
            )

        assertEquals(
            listOf(
                "Fish & chips cost <2 coins> at \"The Anchor\" (R&amp;D).",
                "The lighthouse keepers sing.",
            ),
            said(spoken),
        )
    }

    @Test
    fun `reading starts at the sentence holding the start of the top line, or the next one`() =
        runTest {
            val spoken = spokenOf(RIVERWOOD)

            assertEquals(GuideSentence(1, 24, 1, 58), spoken.startAt(0))
            // The sentence the line's start is in began on the line before.
            assertEquals(GuideSentence(4, 0, 5, 13), spoken.startAt(5))
            assertEquals(GuideSentence(5, 48, 7, 26), spoken.startAt(6))
            // A picture drawn in symbols isn't read; the table after it is.
            assertEquals(GuideSentence(13, 0, 13, 47), spoken.startAt(9))
            assertEquals(GuideSentence(15, 0, 15, 69), spoken.startAt(15))
        }

    @Test
    fun `reading can start at any letter of a line, as at a search's find`() = runTest {
        val spoken = spokenOf(RIVERWOOD)

        assertEquals(GuideSentence(5, 14, 5, 47), spoken.startAt(line = 5, column = 20))
        // The space after a full stop is before the next sentence.
        assertEquals(GuideSentence(5, 14, 5, 47), spoken.startAt(line = 5, column = 13))
        assertEquals(GuideSentence(4, 0, 5, 13), spoken.startAt(line = 5, column = 12))
    }

    @Test
    fun `there's nothing to read after a guide's last words`() = runTest {
        val spoken = spokenOf(listOf("The end.", "", "  +--+", "  |  |", "  +--+"))

        assertNotNull(spoken.startAt(0))
        assertNull(spoken.startAt(1))
        assertNull(spokenOf(listOf("=====", "", "-----")).startAt(0))
    }

    @Test
    fun `reading starts where it's asked, its first sentence named by the turn and place`() =
        runTest {
            val spoken = spokenOf(RIVERWOOD)
            val sentence = checkNotNull(spoken.startAt(line = 5, column = 20))
            spoken.newTurn()

            val start = spoken.readFrom(sentence)

            assertEquals(Url("part-1.xhtml"), start.href)
            assertEquals("#t1l5c14", start.locations.cssSelector)
            assertEquals(
                listOf(
                    "Knock once and he sends you away.",
                    "The ferry leaves from the south bank at dawn, and the ferryman takes one " +
                        "coin from each traveller and Old Tom's dog for nothing.",
                ),
                sentencesFrom(spoken, start).take(2).map { it.text.highlight },
            )
        }

    @Test
    fun `a long guide is read in parts of 400 lines at most, ending after a blank line`() =
        runTest {
            // Paragraphs of six lines and a blank one, each a sentence: so 57 to a part, the
            // last line of each part blank.
            val spoken = spokenOf(paragraphs(1_000))
            val parts = spoken.publication.readingOrder

            val lastOfFirst = checkNotNull(spoken.startAt(56 * 7))
            val firstOfSecond = checkNotNull(spoken.startAt(57 * 7))

            assertEquals(18, parts.size)
            assertEquals(parts[0].url(), spoken.readFrom(lastOfFirst).href)
            assertEquals(parts[1].url(), spoken.readFrom(firstOfSecond).href)
            // Each paragraph is read whole, on either side of the edge between parts.
            assertEquals(
                listOf(paragraphSentence(56), paragraphSentence(57)),
                said(spoken, from = 56 * 7).take(2),
            )
        }

    @Test
    fun `a part holds 32 KB of the guide at most, however long its lines`() = runTest {
        // Lines of 1,000 letters, and their line breaks: 32 to a part.
        val spoken = spokenOf(List(320) { "x".repeat(999) + "." })

        assertEquals(10, spoken.publication.readingOrder.size)
    }

    @Test
    fun `as a part is read, the next one is read ahead, in the background`() = runTest {
        val reads = CopyOnWriteArrayList<Int>()
        // Three parts, from lines 0, 399 and 798.
        val spoken = spokenOf(paragraphs(150)) { reads += it }
        val start = spoken.readFrom(checkNotNull(spoken.startAt(0)))

        // The speech reader reads the first part.
        assertTrue(checkNotNull(spoken.publication.content(start)).iterator().hasNext())

        // The second part is read too, and not the third.
        soon { 399 in reads }
        assertEquals(listOf(0, 399), reads.distinct())
    }

    @Test
    fun `reading ahead stops as reading stops or jumps`() = runTest {
        readingAheadStops { it.stopReading() }
        readingAheadStops { it.newTurn() }
    }

    /** Checks that reading the next part ahead stops once [stop] is done to the guide. */
    private suspend fun readingAheadStops(stop: (SpokenGuide) -> Unit) {
        // Reading the second part ahead waits.
        val held = CompletableDeferred<Unit>()
        val reading = CompletableDeferred<Unit>()
        var readOn = false
        val spoken =
            spokenOf(paragraphs(150)) { from ->
                if (from == 399) {
                    reading.complete(Unit)
                    held.await()
                    readOn = true
                }
            }
        val start = spoken.readFrom(checkNotNull(spoken.startAt(0)))
        checkNotNull(spoken.publication.content(start)).iterator().hasNext()
        reading.await()

        stop(spoken)
        held.complete(Unit)

        Thread.sleep(SETTLE_MILLIS)
        assertFalse(readOn)
    }

    @Test
    fun `a sentence read before reading starts again or jumps isn't found`() = runTest {
        val spoken = spokenOf(RIVERWOOD)
        val read = sentencesOf(spoken)[2]
        assertEquals(GuideSentence(5, 14, 5, 47), spoken.sentenceOn(read))

        spoken.newTurn()

        assertNull(spoken.sentenceOn(read))
    }

    @Test
    fun `a sentence being found as reading jumps isn't found`() = runTest {
        val read = sentencesOf(spokenOf(RIVERWOOD))[2]
        // Read aloud anew, the guide's part is read again to find the sentence, which waits.
        val held = CompletableDeferred<Unit>()
        val reading = CompletableDeferred<Unit>()
        val spoken =
            spokenOf(RIVERWOOD) {
                reading.complete(Unit)
                held.await()
            }

        val found = async { spoken.sentenceOn(read) }
        reading.await()
        spoken.newTurn()
        held.complete(Unit)

        assertNull(found.await())
    }

    @Test
    fun `a sentence that isn't one of the guide's isn't found`() = runTest {
        val spoken = spokenOf(RIVERWOOD)
        val read = sentencesOf(spoken)[2]

        fun at(href: String, selector: String) =
            read.copy(
                href = checkNotNull(Url(href)),
                locations = Locator.Locations(otherLocations = mapOf("cssSelector" to selector)),
            )

        assertNotNull(spoken.sentenceOn(at("part-1.xhtml", "#t0l5c14")))
        // Not where a sentence starts, past the guide's end, in another part, or not a guide's.
        assertNull(spoken.sentenceOn(at("part-1.xhtml", "#t0l5c15")))
        assertNull(spoken.sentenceOn(at("part-1.xhtml", "#t0l99c0")))
        assertNull(spoken.sentenceOn(at("part-2.xhtml", "#t0l5c14")))
        assertNull(spoken.sentenceOn(at("part-1.xhtml", "#t0p5s14")))
    }

    @Test
    fun `once reading stops, every part reads as empty at once`() = runTest {
        val spoken = spokenOf(RIVERWOOD)
        val start = spoken.readFrom(checkNotNull(spoken.startAt(0)))

        spoken.stopReading()

        assertTrue(sentencesFrom(spoken, start).isEmpty())
        // Reading again reads it all.
        assertEquals(
            7,
            sentencesFrom(spoken, spoken.readFrom(checkNotNull(spoken.startAt(0)))).size,
        )
    }

    @Test
    fun `a guide that can't be read any more, as once it's closed, has nothing to read`() =
        runTest {
            val spoken = spokenOf(RIVERWOOD)

            opened.single().close()

            assertNull(spoken.startAt(0))
        }

    private companion object {
        /**
         * A guide's top, with a title, a paragraph whose sentences run across its lines, a picture
         * drawn in symbols and a table.
         */
        val RIVERWOOD =
            listOf(
                "=".repeat(80),
                "                        RIVERWOOD - A COMPLETE WALKTHROUGH",
                "=".repeat(80),
                "",
                "The river runs past the mill, and the miller sells fresh bread to anyone who",
                "knocks twice. Knock once and he sends you away. The ferry leaves from the",
                "south bank at dawn, and the ferryman takes one coin from each traveller and",
                "Old Tom's dog for nothing.",
                "",
                "    +------+------+",
                "    |      |      |",
                "    +------+------+",
                "",
                "Item            Price          Where to find it",
                "Bread           2 coins        At the mill, from the miller himself",
                "Fish            5 coins        At the ferry, from the ferryman's wife",
            )

        /** [count] paragraphs of six lines, each a sentence, and a blank line after each. */
        fun paragraphs(count: Int): List<String> =
            (0 until count).flatMap { paragraph ->
                listOf(
                    "Paragraph $paragraph starts here and",
                    "goes on down the screen for a while,",
                    "line after line, as paragraphs do in",
                    "the guides that players write about",
                    "the games they love the most, until",
                    "it ends at last.",
                    "",
                )
            }

        /** The sentence paragraph [index] of [paragraphs] reads as. */
        fun paragraphSentence(index: Int) =
            "Paragraph $index starts here and goes on down the screen for a while, line after " +
                "line, as paragraphs do in the guides that players write about the games they " +
                "love the most, until it ends at last."

        const val SOON_TRIES = 200
        const val SOON_PAUSE_MILLIS = 10L
        const val SETTLE_MILLIS = 200L
    }
}
