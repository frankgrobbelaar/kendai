package io.github.frankgrobbelaar.kendai.books

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideSectionsTest {
    private fun sectionsOf(text: String): FoundSections {
        val lines = text.lines()
        val finder = SectionFinder(lines.size)
        lines.forEach(finder::add)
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
}
