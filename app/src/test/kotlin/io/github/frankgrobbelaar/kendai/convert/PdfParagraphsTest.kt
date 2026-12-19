package io.github.frankgrobbelaar.kendai.convert

import org.junit.Assert.assertEquals
import org.junit.Test

class PdfParagraphsTest {
    /**
     * A line of [text] [row] lines down a page of 10-point text, [indent] points in, ending at
     * [right], the text's right edge unless it's a paragraph's last.
     */
    private fun line(
        text: String,
        row: Int,
        indent: Float = 0f,
        right: Float = RIGHT,
        size: Float = BODY,
        top: Float = TOP,
        measured: Boolean = false,
    ): PdfLine {
        val y = top + row * STEP
        return PdfLine(text, LEFT + indent, y, right, y + size * 0.7f, size, measured)
    }

    private fun texts(vararg pages: List<PdfLine>, shows: (Int) -> Boolean = { false }) =
        PdfParagraphs(pages.toList(), shows = shows).parts.map { part ->
            when (part) {
                is PdfPart.Text -> if (part.level == 0) part.text else "h${part.level} ${part.text}"
                is PdfPart.Picture -> "picture of page ${part.page}"
                is PdfPart.Table ->
                    "table " + part.rows.joinToString(" / ") { it.joinToString(" | ") }
                is PdfPart.Figure -> "figure on page ${part.page}: ${part.said}".trimEnd(':', ' ')
            }
        }

    @Test
    fun `lines that run to the end make a paragraph, and an indented one starts the next`() {
        val page =
            listOf(
                line("It was the best of times, it was the worst", 0),
                line("of times, it was the age of wisdom.", 1),
                line("It was the epoch of belief, it was the", 2, indent = 12f),
                line("epoch of incredulity.", 3, right = 200f),
                line("Plain as can be.", 4, right = 200f),
            )

        assertEquals(
            listOf(
                "It was the best of times, it was the worst of times, it was the age of wisdom.",
                "It was the epoch of belief, it was the epoch of incredulity.",
                "Plain as can be.",
            ),
            texts(page),
        )
    }

    @Test
    fun `a gap between lines starts a paragraph`() {
        val page =
            listOf(
                line("One paragraph that runs right to the end", 0),
                line("of its line, and then some", 1, right = 200f),
                line("Another after a gap, though the one before", 3),
                line("didn't end a sentence.", 4, right = 200f),
            )

        assertEquals(
            listOf(
                "One paragraph that runs right to the end of its line, and then some",
                "Another after a gap, though the one before didn't end a sentence.",
            ),
            texts(page),
        )
    }

    @Test
    fun `words broken at the end of a line are made whole, and ligatures spelled out`() {
        val page =
            listOf(
                line("A conver-", 0),
                line("sation about the begin\u0002", 1),
                line("ning of Jean-", 2),
                line("Paul’s ﬁrst  book—", 3),
                line("and its ending.", 4, right = 200f),
            )

        assertEquals(
            listOf("A conversation about the beginning of Jean-Paul’s first book—and its ending."),
            texts(page),
        )
    }

    @Test
    fun `running heads, feet and page numbers are left out, though a chapter's heading isn't`() {
        val words = listOf("It was the best of times.", "Call me Ishmael.", "Happy families.")
        val pages = words.mapIndexed { i, text ->
            listOfNotNull(
                line("A TALE OF TWO CITIES", 0, size = 8f, top = 30f),
                line("CHAPTER I", 1, size = 16f).takeIf { i == 0 },
                line("The text of a page runs to the right edge", 3),
                line("of it, on and on, and then it stops with", 4),
                line(text, 5, right = 200f),
                line("${i + 1}", 50, indent = 100f, right = LEFT + 110f, size = 8f),
            )
        }

        val texts = texts(*pages.toTypedArray())

        assertEquals("h1 CHAPTER I", texts.first())
        assertEquals(
            words.map {
                "The text of a page runs to the right edge of it, on and on, and then it stops with $it"
            },
            texts.drop(1),
        )
    }

    @Test
    fun `a line of the text that comes back at a page's top stays, and so does a scene break`() {
        val pages =
            List(3) {
                listOf(
                    line("“Yes.”", 0, indent = 12f, right = 120f),
                    line("said the Queen, and she ran on and on to the", 1, indent = 12f),
                    line("end of the line.", 2, right = 200f),
                    line("* * *", 4, indent = 200f, right = 240f),
                )
            }

        assertEquals(
            List(3) {
                    listOf(
                        "“Yes.”",
                        "said the Queen, and she ran on and on to the end of the line.",
                        "* * *",
                    )
                }
                .flatten(),
            texts(*pages.toTypedArray()),
        )
    }

    @Test
    fun `a section numbered in big Roman numerals stays, though front matter's page numbers go`() {
        val pages =
            listOf(
                listOf(
                    line("A preface that runs right to the end of", 0),
                    line("its line, and stops.", 1, right = 200f),
                    line("xii", 50, indent = 200f, right = 300f),
                ),
                listOf(
                    line("II", 0, indent = 200f, right = 300f),
                    line("The second part starts here, and runs on", 2),
                    line("to its end.", 3, right = 200f),
                ),
            )

        assertEquals(
            listOf(
                "A preface that runs right to the end of its line, and stops.",
                "II",
                "The second part starts here, and runs on to its end.",
            ),
            texts(*pages.toTypedArray()),
        )
    }

    @Test
    fun `a word in small print made of Roman numerals' letters isn't a page number`() {
        val page =
            listOf(
                line("The text runs right to the end of its line", 0),
                line("and stops.", 1, right = 200f),
                line("mild", 3, indent = 100f, right = 140f, size = 8f),
                line("xiv", 50, indent = 200f, right = 300f, size = 8f),
            )

        assertEquals(
            listOf("The text runs right to the end of its line and stops.", "mild"),
            texts(page),
        )
    }

    @Test
    fun `headings measured at about the same size are at one level`() {
        val page =
            listOf(
                line("One", 0, size = 23.9f, measured = true),
                line("The first chapter runs right to the end of", 3, measured = true),
                line("its line.", 4, right = 200f, measured = true),
                line("Two", 6, size = 23.4f, measured = true),
                line("The second chapter runs right to the end of", 9, measured = true),
                line("its line.", 10, right = 200f, measured = true),
                line("Three", 12, size = 22.8f, measured = true),
                line("A part", 15, size = 16f, measured = true),
                line("The third chapter runs right to the end of", 17, measured = true),
                line("its line.", 18, right = 200f, measured = true),
            )

        assertEquals(
            listOf(
                "h1 One",
                "The first chapter runs right to the end of its line.",
                "h1 Two",
                "The second chapter runs right to the end of its line.",
                "h1 Three",
                "h2 A part",
                "The third chapter runs right to the end of its line.",
            ),
            texts(page),
        )
    }

    @Test
    fun `sizes measured from how tall letters are drawn are the text's when they're near it`() {
        val page =
            listOf(
                line("CHAPTER ONE", 0, size = 15f, measured = true),
                line("The text of the chapter runs to the right edge", 3, measured = true),
                line("of the page, on and on, and then it ends", 4, size = 11f, measured = true),
                line("on a sea.", 5, right = 200f, size = 8.5f, measured = true),
            )

        assertEquals(
            listOf(
                "h1 CHAPTER ONE",
                "The text of the chapter runs to the right edge of the page, on and on, and then it " +
                    "ends on a sea.",
            ),
            texts(page),
        )
    }

    @Test
    fun `a PDF without text has nothing to convert, so its pages aren't looked at`() {
        val parts = PdfParagraphs(listOf(emptyList(), emptyList())) { error("Looked at $it") }.parts

        assertEquals(emptyList<PdfPart>(), parts)
    }

    @Test
    fun `a paragraph carries on over a page, unless the next page starts one`() {
        val pages =
            listOf(
                listOf(
                    line("The first page ends in the middle of a", 0),
                    line("sentence, which carries on over the", 1),
                ),
                listOf(
                    line("page, and ends there.", 0, right = 200f),
                    line("A new paragraph starts. It runs to the", 1, indent = 12f),
                    line("end of the page.", 2),
                ),
                listOf(
                    line("Another starts the page.", 0, indent = 12f, right = 200f),
                    line("A last one runs to the right edge of the", 1, indent = 12f),
                    line("page and ends. It's a whole sentence.", 2),
                ),
                listOf(line("But this one starts on the next page.", 0, right = 200f)),
            )

        assertEquals(
            listOf(
                "The first page ends in the middle of a sentence, which carries on over the page, and ends there.",
                "A new paragraph starts. It runs to the end of the page.",
                "Another starts the page.",
                "A last one runs to the right edge of the page and ends. It's a whole sentence.",
                "But this one starts on the next page.",
            ),
            texts(*pages.toTypedArray()),
        )
    }

    @Test
    fun `read aloud, a paragraph is split where its page ends, though not where a column does`() {
        val half = LEFT + (RIGHT - LEFT) / 2
        val pages =
            listOf(
                listOf(
                    line("The first page ends in the middle of a", 0),
                    line("sentence, which carries on over the", 1),
                ),
                listOf(
                    line("page, and runs on", 0, right = half),
                    line("down the column", 1, right = half),
                    PdfLine("and into the next.", half + 20, TOP, RIGHT, TOP + 7, BODY),
                ),
            )

        val parts = PdfParagraphs(pages, acrossPages = false) { false }.parts

        assertEquals(
            listOf(
                PdfPart.Text(
                    0,
                    "The first page ends in the middle of a sentence, which carries on over the",
                ),
                PdfPart.Text(1, "page, and runs on down the column and into the next."),
            ),
            parts,
        )
    }

    @Test
    fun `a paragraph carries on in the next column`() {
        val half = LEFT + (RIGHT - LEFT) / 2
        val page =
            listOf(
                line("The left column", 0, right = half),
                line("runs down to the", 1, right = half),
                line("bottom and on", 2, right = half),
                PdfLine("into the right one.", half + 20, TOP, RIGHT, TOP + 7, BODY),
            )

        assertEquals(
            listOf("The left column runs down to the bottom and on into the right one."),
            texts(page),
        )
    }

    @Test
    fun `headings are told by their size, the biggest first, and a drop cap joins its paragraph`() {
        val page =
            listOf(
                line("A Book", 0, size = 24f),
                line("Chapter One", 3, size = 16f),
                line("A Part", 5, size = 12f),
                line("T", 7, size = 30f),
                line("he part begins.", 7, indent = 24f, right = 200f),
            )

        assertEquals(
            listOf("h1 A Book", "h2 Chapter One", "h3 A Part", "The part begins."),
            texts(page),
        )
    }

    @Test
    fun `a heading's lines go together, though they're farther apart than the text's`() {
        val page =
            listOf(
                line("Alice's Adventures", 0, size = 24f),
                line("in Wonderland", 2, size = 24f),
                line("Alice was beginning to get very tired of", 4),
                line("sitting by her sister on the bank.", 5, right = 200f),
            )

        assertEquals(
            listOf(
                "h1 Alice's Adventures in Wonderland",
                "Alice was beginning to get very tired of sitting by her sister on the bank.",
            ),
            texts(page),
        )
    }

    @Test
    fun `a short line that ends a sentence ends its paragraph, as dialogue's do`() {
        val page =
            listOf(
                line("“What is his name?”", 0, indent = 12f, right = 200f),
                line("“Bingley.”", 1, indent = 12f, right = 150f),
                line("“Is he married or single?”", 2, indent = 12f, right = 250f),
                line("“Oh! single, my dear, to be sure! A single man of", 3, indent = 12f),
                line("large fortune. What a fine thing for our girls!”", 4, right = 380f),
            )

        assertEquals(
            listOf(
                "“What is his name?”",
                "“Bingley.”",
                "“Is he married or single?”",
                "“Oh! single, my dear, to be sure! A single man of large fortune. " +
                    "What a fine thing for our girls!”",
            ),
            texts(page),
        )
    }

    @Test
    fun `a list's or a poem's short lines are lines of their own, unless a sentence runs on`() {
        val page =
            listOf(
                line("The Mock Turtle sang this, very slowly and sadly, to", 0),
                line("the Gryphon and to Alice, who listened to the old", 1),
                line("tune:", 2, right = 150f),
                line("Beautiful Soup, so rich and green,", 3, indent = 40f, right = 300f),
                line("Waiting in a hot tureen!", 4, indent = 40f, right = 260f),
                line("CHAPTER X. The Lobster Quadrille", 5, right = 280f),
                line("CHAPTER XI. Who Stole the", 6, right = 240f),
                line("(tarts) and why?", 7, right = 200f),
            )

        assertEquals(
            listOf(
                "The Mock Turtle sang this, very slowly and sadly, to the Gryphon and to Alice, who " +
                    "listened to the old tune:",
                "Beautiful Soup, so rich and green,",
                "Waiting in a hot tureen!",
                "CHAPTER X. The Lobster Quadrille",
                "CHAPTER XI. Who Stole the (tarts) and why?",
            ),
            texts(page),
        )
    }

    @Test
    fun `paragraphs a little farther apart than their lines are told apart`() {
        val page =
            listOf(
                line("The first paragraph runs right to the end of", 0),
                line("its line, and ends at the edge by chance.", 1),
                line("The second starts a little lower down, and", 2, top = TOP + 4f),
                line("then carries on.", 3, right = 200f, top = TOP + 4f),
            )

        assertEquals(
            listOf(
                "The first paragraph runs right to the end of its line, and ends at the edge by chance.",
                "The second starts a little lower down, and then carries on.",
            ),
            texts(page),
        )
    }

    @Test
    fun `a sentence that runs to the edge carries on in lower case, past a gap a picture leaves`() {
        val page =
            listOf(
                line("The garden was full of roses, and the", 0),
                line("gardeners were painting them red. Then", 6),
                line("the Queen came.", 7, right = 200f),
                line("Everyone bowed low.", 12, right = 200f),
            )

        assertEquals(
            listOf(
                "The garden was full of roses, and the gardeners were painting them red. Then the Queen came.",
                "Everyone bowed low.",
            ),
            texts(page),
        )
    }

    @Test
    fun `a centred line doesn't run on into the next, though it starts in lower case`() {
        val page =
            listOf(
                line("The chapter before ends with a line that runs", 0),
                line("to the end.", 1, right = 200f),
                line("CHAPTER XIII", 3, indent = 180f, right = 330f),
                line("it was a dark and stormy night, and the rain fell", 5),
                line("in torrents.", 6, right = 200f),
            )

        assertEquals(
            listOf(
                "The chapter before ends with a line that runs to the end.",
                "CHAPTER XIII",
                "it was a dark and stormy night, and the rain fell in torrents.",
            ),
            texts(page),
        )
    }

    @Test
    fun `one line across both columns doesn't move the column's edge`() {
        val half = 300f
        val page =
            listOf(
                line("A sentence ends at the edge of the column.", 0, right = half),
                line("The paragraph carries on in the column", 1, right = half),
                line("and ends here.", 2, right = 150f),
                line("A line that PDFium runs on into a table's row beside it", 3),
            )

        assertEquals(
            listOf(
                "A sentence ends at the edge of the column. The paragraph carries on in the column " +
                    "and ends here.",
                "A line that PDFium runs on into a table's row beside it",
            ),
            texts(page),
        )
    }

    @Test
    fun `a big letter with the text below it, not beside it, is a heading`() {
        val page =
            listOf(
                line("I", 0, indent = 200f, right = 290f, size = 30f),
                line("It is a truth universally acknowledged, that a single", 3),
                line("man must be in want of a wife.", 4, right = 300f),
            )

        assertEquals(
            listOf(
                "h1 I",
                "It is a truth universally acknowledged, that a single man must be in want of a wife.",
            ),
            texts(page),
        )
    }

    @Test
    fun `a drop cap read first on its page joins its paragraph, and the one before carries on`() {
        val pages =
            listOf(
                listOf(line("The chapter before carries on over the page, in", 0)),
                listOf(
                    line("W", 6, right = 92f, size = 30f),
                    line("the middle of a sentence, and on to the end of", 0),
                    line("its line.", 1, right = 150f),
                    line("Another paragraph follows.", 2, indent = 12f, right = 250f),
                    line("CHAPTER IV", 4, indent = 150f, right = 300f, size = 16f),
                    line("HEN Jane and Elizabeth were alone, the", 6, indent = 24f),
                    line("former told her sister everything.", 7, right = 300f),
                ),
            )

        assertEquals(
            listOf(
                "The chapter before carries on over the page, in the middle of a sentence, and on to " +
                    "the end of its line.",
                "Another paragraph follows.",
                "h1 CHAPTER IV",
                "WHEN Jane and Elizabeth were alone, the former told her sister everything.",
            ),
            texts(*pages.toTypedArray()),
        )
    }

    @Test
    fun `a drop cap keeps the quote that opens its paragraph`() {
        val page =
            listOf(
                line("“ W", 0, right = 92f, size = 30f),
                line("ell, my dear,” said Mr. Bennet to his wife, as", 0, indent = 24f),
                line("they were at breakfast the next morning.", 1, right = 300f),
            )

        assertEquals(
            listOf(
                "“Well, my dear,” said Mr. Bennet to his wife, as they were at breakfast the next morning."
            ),
            texts(page),
        )
    }

    @Test
    fun `a drop cap that's a word of its own keeps a space after it, as the text's words say`() {
        val page =
            listOf(
                line("I", 0, right = 84f, size = 30f),
                line("was born in the year 1632, in the city of York, of", 0, indent = 24f),
                line("a good family. I was told so, and I was glad of it,", 1, indent = 24f),
                line("though it was not of that country.", 2, right = 300f),
                line("A", 4, right = 84f, size = 30f),
                line("nother year went by, and I was sent to sea.", 4, indent = 24f, right = 400f),
            )

        assertEquals(
            listOf(
                "I was born in the year 1632, in the city of York, of a good family. I was told so, " +
                    "and I was glad of it, though it was not of that country.",
                "Another year went by, and I was sent to sea.",
            ),
            texts(page),
        )
    }

    @Test
    fun `Chinese and Japanese lines join without spaces, and their own stops end sentences`() {
        val page =
            listOf(
                line("「吾輩は猫である。名前はまだ無い。どこで生れたかとんと見当がつかぬ。何でも", 0),
                line("薄暗いじめじめした所でニャーニャー泣いていた事だけは記憶している。」", 1, right = 400f),
                line("吾輩はここで始めて人間というものを見た。", 2, indent = 10f, right = 300f),
            )

        assertEquals(
            listOf(
                "「吾輩は猫である。名前はまだ無い。どこで生れたかとんと見当がつかぬ。何でも" + "薄暗いじめじめした所でニャーニャー泣いていた事だけは記憶している。」",
                "吾輩はここで始めて人間というものを見た。",
            ),
            texts(page),
        )
    }

    /** A line [row] lines down that's a table's row, its [cells] each starting where it says. */
    private fun row(row: Int, vararg cells: Pair<String, Float>): PdfLine {
        val y = TOP + row * STEP
        val drawn = cells.map { (text, left) -> PdfCell(text, left, left + text.length * 5f) }
        return PdfLine(
            cells.joinToString(" ") { it.first },
            drawn.first().left,
            y,
            drawn.last().right,
            y + BODY * 0.7f,
            BODY,
            cells = drawn,
        )
    }

    @Test
    fun `lines whose cells line up in columns are a table, a column left empty in a row too`() {
        val page =
            listOf(
                line(
                    "The birds of the garden weigh little, the wren least of all.",
                    0,
                    right = 400f,
                ),
                row(2, "Bird" to LEFT, "Weight" to 200f, "Wingspan" to 320f),
                row(3, "Robin" to LEFT, "18 g" to 200f, "21 cm" to 320f),
                row(4, "Blue tit" to LEFT, "11 g" to 200f),
                row(5, "Wren" to LEFT, "10 g" to 200f, "15 cm" to 320f),
                line("The wren is the smallest of them.", 7, right = 300f),
            )

        assertEquals(
            listOf(
                "The birds of the garden weigh little, the wren least of all.",
                "table Bird | Weight | Wingspan / Robin | 18 g | 21 cm / Blue tit | 11 g |  / " +
                    "Wren | 10 g | 15 cm",
                "The wren is the smallest of them.",
            ),
            texts(page),
        )
    }

    @Test
    fun `a paragraph's lines with wide spaces in different places aren't a table`() {
        val page =
            listOf(
                row(0, "The narrow column" to LEFT, "stretches its spaces" to 250f),
                row(1, "wide, so that one of its lines can look" to LEFT, "like cells." to 290f),
            )

        assertEquals(
            listOf(
                "The narrow column stretches its spaces wide, so that one of its lines can look " +
                    "like cells."
            ),
            texts(page),
        )
    }

    @Test
    fun `a page without text is a picture if it shows anything`() {
        val pages = listOf(listOf(line("Words.", 0, right = 200f)), emptyList(), emptyList())

        assertEquals(
            listOf("Words.", "picture of page 1"),
            texts(*pages.toTypedArray()) { it == 1 },
        )
    }

    private companion object {
        const val LEFT = 72f
        const val RIGHT = 540f
        const val TOP = 72f
        const val BODY = 10f
        const val STEP = 12f
    }
}
