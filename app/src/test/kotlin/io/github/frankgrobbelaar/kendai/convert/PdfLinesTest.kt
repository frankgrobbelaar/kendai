package io.github.frankgrobbelaar.kendai.convert

import org.junit.Assert.assertEquals
import org.junit.Test

class PdfLinesTest {
    /**
     * A column of [text] written top to bottom on a page [WIDTH] points wide, its 12-point letters
     * from [top] down, at [x] points from the left.
     */
    private fun column(text: String, x: Float, top: Float = TOP) =
        DrawnLine(PdfLine(text, x, top, x + SIZE, top + text.length * SIZE, SIZE), upright = true)

    /** A line of [text] written across, [top] points down. */
    private fun across(text: String, top: Float, size: Float = SIZE) =
        DrawnLine(PdfLine(text, 72f, top, 72f + text.length * size / 2, top + size, size), false)

    @Test
    fun `a page written top to bottom is read right to left, its columns turned to run across`() {
        val page =
            listOf(
                // PDFium may give the columns left to right.
                column("それは書生という人間中で一番獰悪な種族であった。", x = 278f),
                column("吾輩はここで始めて人間というものを見た。", x = 299f, top = TOP + SIZE),
                column("だけは記憶している。", x = 320f),
                column("吾輩は猫である。名前はまだ無い。", x = 341f, top = TOP + SIZE),
                across("12", top = 570f, size = 9f),
            )

        val lines = laidOut(page, WIDTH)

        assertEquals(
            listOf(
                "吾輩は猫である。名前はまだ無い。",
                "だけは記憶している。",
                "吾輩はここで始めて人間というものを見た。",
                "それは書生という人間中で一番獰悪な種族であった。",
            ),
            lines.map { it.text },
        )
        // The first column, indented a letter, starts a letter further along its line.
        val first = lines.first()
        assertEquals(TOP + SIZE, first.left)
        assertEquals(WIDTH - (341f + SIZE), first.top)
        assertEquals(WIDTH - 341f, first.bottom)
        assertEquals(TOP + SIZE + 16 * SIZE, first.right)
    }

    @Test
    fun `a page set in tiers reads the top tier's columns before the bottom's`() {
        val page =
            listOf(
                column("下の段の二行目です。", x = 300f, top = 400f),
                column("上の段の一行目です。", x = 360f),
                column("上の段の二行目です。", x = 340f),
                column("下の段の一行目です。", x = 360f, top = 400f),
            )

        assertEquals(
            listOf("上の段の一行目です。", "上の段の二行目です。", "下の段の一行目です。", "下の段の二行目です。"),
            laidOut(page, WIDTH).map { it.text },
        )
    }

    @Test
    fun `a page written across keeps its lines, and drops letters running up or down it`() {
        val page =
            listOf(
                across("The garden path runs past the old wall.", top = 100f),
                DrawnLine(PdfLine("Distance (km)", 40f, 200f, 50f, 290f, 8f), upright = true),
                // Japanese turned on its side, as a chart's label is, among more text across.
                column("売上高", x = 30f, top = 300f),
                across("Each morning the light comes over the hedge.", top = 114f),
            )

        assertEquals(
            listOf(
                "The garden path runs past the old wall.",
                "Each morning the light comes over the hedge.",
            ),
            laidOut(page, WIDTH).map { it.text },
        )
    }

    @Test
    fun `columns turned on their side are read as a page's paragraphs`() {
        val page =
            listOf(
                column("吾輩は猫である。名前はまだ無い。どこで生れたか", x = 362f, top = TOP + SIZE),
                column("とんと見当がつかぬ。何でも薄暗いじめじめした", x = 341f),
                column("所で泣いていた事だけは記憶している。", x = 320f),
                column("吾輩はここで始めて人間というものを見た。", x = 299f, top = TOP + SIZE),
            )

        val parts = PdfParagraphs(listOf(laidOut(page, WIDTH)), shows = { false }).parts

        assertEquals(
            listOf(
                "吾輩は猫である。名前はまだ無い。どこで生れたかとんと見当がつかぬ。何でも薄暗いじめじめした" + "所で泣いていた事だけは記憶している。",
                "吾輩はここで始めて人間というものを見た。",
            ),
            parts.map { (it as PdfPart.Text).text },
        )
    }

    @Test
    fun `a line's words far apart are in cells of their own, and close together in one`() {
        val words =
            listOf(
                PdfCell("Blue", 72f, 92f),
                PdfCell("tit", 95f, 108f),
                PdfCell("11", 200f, 210f),
                PdfCell("g", 213f, 218f),
            )

        assertEquals(
            listOf(PdfCell("Blue tit", 72f, 108f), PdfCell("11 g", 200f, 218f)),
            cellsOf(words, 10f),
        )
        assertEquals(emptyList<PdfCell>(), cellsOf(words.take(2), 10f))
    }

    private companion object {
        const val WIDTH = 420f
        const val TOP = 46f
        const val SIZE = 12f
    }
}
