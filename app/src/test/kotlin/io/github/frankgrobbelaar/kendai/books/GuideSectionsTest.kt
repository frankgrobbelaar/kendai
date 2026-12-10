package io.github.frankgrobbelaar.kendai.books

import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideSectionsTest {
    private fun sectionsOf(text: String): FoundSections {
        val lines = text.lines()
        val finder = SectionFinder(lines.size, GuideEncoding.Utf8)
        for (line in lines) {
            val bytes = line.toByteArray()
            finder.add(bytes, bytes.size)
        }
        return finder.finish()
    }

    @Test
    fun `codes listed in the contents start their sections where they head them again`() {
        val text = SampleGuides.starfall()
        val lines = text.lines()

        val found = sectionsOf(text)

        assertEquals(SectionsFrom.Codes, found.from)
        assertEquals(
            listOf("INT00", "WLK01", "WLK02", "WLK03", "WLK04", "BOS01", "ITM01"),
            found.sections.map { it.code },
        )
        // Their titles are the contents', not their headings' in capitals, nor the line that
        // tells the reader how to find them.
        assertEquals(
            listOf(
                "Introduction",
                "Basics",
                "The Docks",
                "The Sunken Archive",
                "Glass Marshes",
                "Bosses",
                "Items",
            ),
            found.sections.map { it.title },
        )
        assertEquals(
            listOf(
                "[INT00] INTRODUCTION",
                "[WLK01] BASICS",
                "[WLK02] CHAPTER 2: THE DOCKS",
                "[WLK03] CHAPTER 3: THE SUNKEN ARCHIVE",
                "[WLK04] CHAPTER 4: GLASS MARSHES",
                "[BOS01] BOSSES",
                "[ITM01] ITEMS",
            ),
            found.sections.map { lines[it.line] },
        )
        // The headings within them are set in bold.
        val headings = found.headings.map { lines[it].trim() }
        assertTrue("3.1  THE FLOODED HALL" in headings)
        assertTrue("THE ARCHIVIST" in headings)
    }

    @Test
    fun `a contents of titles starts its sections where the titles head them again`() {
        val lines = SampleGuides.oceans.lines()

        val found = sectionsOf(SampleGuides.oceans)

        assertEquals(SectionsFrom.Contents, found.from)
        assertEquals(
            listOf("Introduction", "Controls", "Walkthrough", "Secrets"),
            found.sections.map { it.title },
        )
        assertEquals(
            listOf("1. INTRODUCTION", "2. CONTROLS", "3. WALKTHROUGH", "4. SECRETS"),
            found.sections.map { lines[it.line] },
        )
        assertTrue(found.sections.all { it.code == null })
    }

    @Test
    fun `a contents title's section starts at its heading, not a line before it that only says it`() {
        val text =
            """
            GUIDE

            Table of Contents

            1. Introduction
            2. Walkthrough
            3. Items
            4. Credits


            1. INTRODUCTION
            ===============
            Welcome.

            2. WALKTHROUGH
            ==============
            First area.
            Items
            - Potion
            - Ether
            More walking.

            3. ITEMS
            ========
            All the items.

            4. CREDITS
            ==========
            Thanks.
            """
                .trimIndent()
        val lines = text.lines()

        val found = sectionsOf(text)

        assertEquals(SectionsFrom.Contents, found.from)
        assertEquals(
            listOf("1. INTRODUCTION", "2. WALKTHROUGH", "3. ITEMS", "4. CREDITS"),
            found.sections.map { lines[it.line] },
        )
    }

    @Test
    fun `a contents title's section starts at a short line of its own, if no heading says it`() {
        val text =
            """
            Contents
            Getting started
            Boss tactics


            Getting started
            Pick the knight; the mage is hard early on, whatever the forums say.
            Boss tactics
            Stay behind the pillars until the second phase starts, then dodge left.
            """
                .trimIndent()

        val found = sectionsOf(text)

        assertEquals(SectionsFrom.Contents, found.from)
        assertEquals(listOf(5, 7), found.sections.map { it.line })
    }

    @Test
    fun `a log's tags, or a list's, aren't the codes of a guide's sections`() {
        val levels = listOf("INFO", "WARN", "DEBUG", "ERROR")
        val log = buildString {
            repeat(2_000) { appendLine("[${levels[it % 7 % 4]}] request $it handled") }
        }
        val notes = buildString {
            appendLine(
                """
                Shopping
                [TODO] milk
                [DONE] bread
                [WAIT] eggs from the market

                Work
                [TODO] write the report
                [DONE] call Sam
                [WAIT] reply from finance
                """
                    .trimIndent()
            )
            repeat(200) { appendLine("Note $it") }
        }

        assertEquals(SectionsFrom.None, sectionsOf(log).from)
        assertEquals(SectionsFrom.None, sectionsOf(notes).from)
    }

    @Test
    fun `a heading that's repeated, as over each part of a table, isn't a section`() {
        val table = buildString {
            appendLine("My notes on the game")
            appendLine()
            repeat(5) { shop ->
                appendLine(" ITEM               PRICE   WHERE")
                appendLine(" -----------------------------------")
                repeat(20) { appendLine(" Potion $it            ${it * 10}     Shop $shop") }
                appendLine()
            }
        }

        val found = sectionsOf(table)

        assertEquals(SectionsFrom.None, found.from)
        assertEquals(5, found.headings.size)
    }

    @Test
    fun `a guide lists its first thousand sections, and sets the rest's headings in bold`() {
        val text = buildString {
            for (part in 1..1_005) {
                appendLine("PART $part")
                appendLine("==========")
            }
        }

        val found = sectionsOf(text)

        assertEquals(1_000, found.sections.size)
        assertEquals((1_000 until 1_005).map { it * 2 }, found.headings.toList())
    }

    @Test(timeout = 5_000)
    fun `contents with long runs of spaces in them are read in good time`() {
        // Each ends in a digit, so a page number is looked for after the gap, but isn't there.
        val wide = "ab" + " ".repeat(LONGEST_LINE - 6) + "c1"
        val text = buildString {
            appendLine("Contents")
            repeat(200) { appendLine(wide) }
        }

        assertEquals(SectionsFrom.None, sectionsOf(text).from)
    }

    @Test
    fun `lines full of codes take no more to read through than their codes do`() {
        val line = "[ab]".repeat(1_000).toByteArray()
        val lines = MEGABYTE / line.size
        val finder = SectionFinder(lines, GuideEncoding.Utf8)
        val threads = ManagementFactory.getThreadMXBean() as ThreadMXBean
        val before = threads.currentThreadAllocatedBytes

        repeat(lines) { finder.add(line, line.size) }
        finder.finish()

        val allocated = threads.currentThreadAllocatedBytes - before
        assertTrue("$allocated bytes", allocated < MEGABYTE * MOST_PER_BYTE)
    }

    @Test
    fun `without contents, the headings underlined with = are the sections, and the rest within`() {
        val lines = SampleGuides.dungeon.lines()

        val found = sectionsOf(SampleGuides.dungeon)

        assertEquals(SectionsFrom.Headings, found.from)
        assertEquals(listOf("THE CELLAR", "THE TOWER"), found.sections.map { it.title })
        assertEquals(listOf("WINE RACKS", "GUARD ROOM"), found.headings.map { lines[it] })
    }

    @Test
    fun `a guide that marks nothing has no sections`() {
        val found = sectionsOf(SampleGuides.letter)

        assertEquals(SectionsFrom.None, found.from)
        assertTrue(found.sections.isEmpty())
        assertTrue(found.headings.isEmpty())
    }

    @Test
    fun `a section's code in the text links to it, unless no section has that code`() {
        val text = SampleGuides.starfall()
        val found = sectionsOf(text)
        val index =
            GuideIndex(
                length = text.length.toLong(),
                modified = 0,
                encoding = GuideEncoding.Utf8,
                starts = IntArray(text.lines().size + 1),
                columns = 80,
                sections = found.sections,
                sectionsFrom = found.from,
                headings = found.headings,
            )

        val links = index.linksIn(" the Lantern Lens (see [ITM01]), or [XYZ99].")

        assertEquals(1, links.size)
        assertEquals(23..29, links.single().range)
        assertEquals("ITM01", links.single().section.code)
        assertTrue(index.linksIn("No codes here").isEmpty())
    }

    private companion object {
        const val MEGABYTE = 1024 * 1024

        /** The most bytes reading a guide through allocates for each of its bytes. */
        const val MOST_PER_BYTE = 100
    }
}
