@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.speech

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.robolectric.RobolectricTestRunner

/** Which of a guide's lines are read aloud, and how they make its sentences. */
// Readium's URLs are Android's.
@RunWith(RobolectricTestRunner::class)
class SpokenGuideLinesTest : SpokenGuideHarness() {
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
    fun `a table's rows are read one at a time, even rows in lower case, as dotted lines are`() =
        runTest {
            val spoken =
                spokenOf(
                    listOf(
                        "Move            Input",
                        "hadoken         d, df, f + P",
                        "shoryuken       f, d, df + P",
                        "",
                        "Item            Where to find it",
                        "bread           at the mill",
                        "fish            at the ferry",
                        "",
                        "Chapters",
                        "the mill ........................ 4",
                        "the ferry ....................... 9",
                    )
                )

            val found = sentencesOf(spoken).map { checkNotNull(spoken.sentenceOn(it)) }

            assertEquals(
                listOf("Move Input", "hadoken d, df, f + P", "shoryuken f, d, df + P"),
                said(spoken).take(3),
            )
            // No sentence runs on from one row to the next.
            assertTrue(found.all { it.line == it.endLine })
            assertEquals(listOf(0, 1, 2, 4, 5, 6, 8, 9, 10), found.map { it.line }.distinct())
        }

    @Test
    fun `banners drawn in letters and numbers aren't read, though the words after them are`() =
        runTest {
            val banner =
                """
                888888 88  dP 888888    .dP"Y8 88  dP 88   88 88""Yb 88  dP 888888
                  88   88odP  88__      `Ybo." 88odP  88   88 88__dP 88odP  88__
                  88   88"Yb  88""      o.`Y8b 88"Yb  Y8   8P 88"Yb  88"Yb  88""
                  88   88  Yb 888888    8bodP' 88  Yb `YbodP' 88  Yb 88  Yb 888888
                """
                    .trimIndent()
                    .lines()
            val spoken =
                spokenOf(
                    banner +
                        listOf(
                            "",
                            "88888888888 888 .d8888b.",
                            "    888     888 d88P  Y88b",
                            "    888     888 Y88b.",
                            "",
                            "888     888 8888888888",
                            "888     888 888",
                            "8888888888  8888888",
                            "888     888 8888888888",
                            "The walkthrough starts here.",
                            "",
                            "猫",
                        )
                )

            assertEquals(listOf("The walkthrough starts here.", "猫"), said(spoken))
            assertEquals(GuideSentence(13, 0, 13, 28), spoken.startAt(0))
        }

    @Test
    fun `banners drawn in other letters aren't read either`() = runTest {
        val basic =
            """
            d8888b.  .d8b.  .d8888. d888888b  .o88b.
            88  `8D d8' `8b 88'  YP   `88'   d8P  Y8
            88oooY' 88ooo88 `8bo.      88    8P
            88~~~b. 88~~~88   `Y8b.    88    8b
            88   8D 88   88 db   8D   .88.   Y8b  d8
            Y8888P' YP   YP `8888Y' Y888888P  `Y88P'
            """
                .trimIndent()
                .lines()
        val letters =
            """
            HH   HH EEEEEEE LL      LL       OOOOO
            HH   HH EE      LL      LL      OO   OO
            HHHHHHH EEEEE   LL      LL      OO   OO
            HH   HH EE      LL      LL      OO   OO
            HH   HH EEEEEEE LLLLLLL LLLLLLL  OOOOO
            """
                .trimIndent()
                .lines()
        val bars = listOf("  MM      MM", "  MMmmmmmmMM", "  MM      MM")
        val spoken =
            spokenOf(basic + "" + letters + "" + bars + listOf("", "The walkthrough starts here."))

        assertEquals(listOf("The walkthrough starts here."), said(spoken))
    }

    @Test
    fun `lines mixing letters, digits and quotes as a game's guide does are read, three or more in a row`() =
        runTest {
            val examples =
                listOf(
                    listOf("Fire III", "Blizzard III", "Thunder III"),
                    listOf("HP   9999", "MP   999", "Potion   999", "Hi-Potion   999"),
                    listOf("Any%  1h23m45s", "100%  2h01m13s", "Low%  1h58m20s"),
                    listOf("E1M1 Hangar", "E1M2 Toxin", "E1M3 Command"),
                    listOf("4K7B 9Z2D", "X3J5 7Q8M", "P9W2 4L6T"),
                    listOf("C2B6-1DA9", "C2B7-1DA9", "C2B9-1DA9"),
                    listOf(
                        "c.5A > c.5B > 2C > j.236B",
                        "j.2B > j.2C > 5C > 623A",
                        "2A > 5B > 236C",
                    ),
                    listOf("0x7f3a health", "0x7f3c magic", "0x7f3e gold"),
                    listOf(
                        "d41d8cd98f00b204e9800998ecf8427e",
                        "9e107d9d372bb6826bd81d3542a419d6",
                        "e4d909c290d0fb1ca068ffaddf22cbd0",
                    ),
                    listOf("v1.0.2b - Initial", "v1.1.3c - Bosses", "v1.2.0a - Secrets"),
                    listOf("4x4 3x3", "5x5 6x6", "7x7 2x2"),
                    listOf("TvZ TvP TvT", "ZvP ZvT ZvZ", "PvP AoE OoT dB"),
                    listOf("Link`s House", "Zelda`s Room", "Ganon`s Tower"),
                    listOf("AA AB", "BB BA", "AB AA"),
                    listOf("A~B A~C", "B~C B~A", "C~A C~B"),
                    listOf("Mmm Hmm", "Mmm Mmm", "Hmm Mmm"),
                    listOf("SS", "AA", "BB"),
                    listOf("II", "III", "XX"),
                    listOf("Mmmm...", "Zzzz...", "Mmmmmm."),
                )

            for (lines in examples) {
                val said = said(spokenOf(lines)).flatMap { checkNotNull(it).split(SPACE) }
                assertEquals(lines.first(), lines.flatMap { it.split(SPACE) }, said)
            }
        }

    @Test
    fun `two lines in a row that look drawn are read, as a banner takes three at least`() =
        runTest {
            val spoken = spokenOf(listOf("Codes:", "88 d88P 8888", "8bodP 88 MM88MMM", "", "End."))

            assertEquals(listOf("Codes:", "88 d88P 8888 8bodP 88 MM88MMM", "End."), said(spoken))
        }

    @Test
    fun `numbers, codes and single letters are read, on their own or in a sentence`() = runTest {
        val spoken =
            spokenOf(
                listOf(
                    "1. Go to the mill.",
                    "",
                    "The code to the safe is",
                    "4 8 15 16 23",
                    "and it opens the vault.",
                    "",
                    "1998   2001",
                    "",
                    "1. 2. 3.",
                    "",
                    "A B A B X Y",
                    "",
                    "Infinite coins:",
                    "8007F3A2 0063",
                    "8007F3A4 0063",
                )
            )

        assertEquals(
            listOf(
                "1.",
                "Go to the mill.",
                "The code to the safe is 4 8 15 16 23 and it opens the vault.",
                "1998 2001",
                "1.",
                "2.",
                "3.",
                "A B A B X Y",
                "Infinite coins: 8007F3A2 0063 8007F3A4 0063",
            ),
            said(spoken),
        )
    }

    @Test
    fun `rows with tabs, spaced dots or bars between their columns are read one at a time`() =
        runTest {
            val spoken =
                spokenOf(
                    listOf(
                        "potion\theals 50 HP",
                        "elixir\theals all HP",
                        "",
                        "The mill . . . . . . 4",
                        "the ferry  . . . . . 9",
                        "",
                        "| potion | heals 50 HP  |",
                        "| elixir | heals all HP |",
                    )
                )

            val found = sentencesOf(spoken).map { checkNotNull(spoken.sentenceOn(it)) }

            assertEquals(listOf("potion heals 50 HP", "elixir heals all HP"), said(spoken).take(2))
            // No sentence runs on from one row to the next.
            assertTrue(found.all { it.line == it.endLine })
            assertEquals(listOf(0, 1, 3, 4, 6, 7), found.map { it.line }.distinct())
        }

    @Test
    fun `spaced dots or a bar in a sentence run on, unless they line up with the next line's`() =
        runTest {
            val spoken =
                spokenOf(
                    listOf(
                        "Wait . . . what was that noise? Go and check the",
                        "north gate, then come straight back to the hall.",
                        "",
                        "Press A | B to swap weapons, then press the",
                        "shoulder button to throw.",
                        "",
                        "The ferry . . . 9",
                        "the mill  . . . 4",
                        "",
                        "potion | heals 50 HP",
                        "elixir | heals all HP",
                    )
                )

            val found = sentencesOf(spoken).map { checkNotNull(spoken.sentenceOn(it)) }

            assertEquals(
                listOf(
                    "Wait . . . what was that noise?",
                    "Go and check the north gate, then come straight back to the hall.",
                    "Press A | B to swap weapons, then press the shoulder button to throw.",
                ),
                said(spoken).take(3),
            )
            // The rows that line up are read one at a time.
            val rows = found.filter { it.line > 4 }
            assertTrue(rows.all { it.line == it.endLine })
            assertEquals(listOf(6, 7, 9, 10), rows.map { it.line }.distinct())
        }

    @Test
    fun `rows of spaced dots are read one at a time, however long the words before them`() =
        runTest {
            val spoken =
                spokenOf(
                    listOf(
                        // Spaced dots a column apart, as the words before them are odd or even in
                        // length.
                        "The mill . . . . . . 4",
                        "the ferry . . . . . 9",
                        "",
                        "The ferry . . . 9",
                        "the mill . . . 4",
                        "",
                        // Leaders that don't line up at all.
                        "The mill . . . . . . 4",
                        "the long road to the ferry . . . . . . 9",
                    )
                )

            val found = sentencesOf(spoken).map { checkNotNull(spoken.sentenceOn(it)) }

            // No sentence runs on from one row to the next.
            assertTrue(found.all { it.line == it.endLine })
            assertEquals(listOf(0, 1, 3, 4, 6, 7), found.map { it.line }.distinct())
        }

    @Test
    fun `rows of marks beside words, as dots to a page, rules and long arrows, aren't read`() =
        runTest {
            val spoken =
                spokenOf(
                    listOf(
                        "Fire Rod ........... Dungeon 3",
                        "",
                        "=== THE MILL ===",
                        "",
                        "From the gate ---> the bridge <=== the ford.",
                        "",
                        "Sword  \u2192 \u2192 \u2192  Shield  >>>  Bow",
                        "",
                        "\u2502 Rope \u2502 20 \u2502",
                        "",
                        // An ellipsis, and marks that end a sentence, are read as they're written.
                        "Wait... the door opens!!!",
                    )
                )

            assertEquals(
                listOf(
                    "Fire Rod Dungeon 3",
                    "THE MILL",
                    "From the gate the bridge the ford.",
                    "Sword Shield Bow",
                    "Rope 20",
                    "Wait... the door opens!!!",
                ),
                said(spoken),
            )
        }

    @Test
    fun `justified lines spaced out between their words run on, but a table's rows don't`() =
        runTest {
            val spoken =
                spokenOf(
                    listOf(
                        "The  old miller keeps his ledger in the loft",
                        "above  the  great  wheel,  which still turns",
                        "whenever    the    river    runs   high   in",
                        // Two spaces after the full stop, and two more as the line is justified.
                        "spring.    Climb   the   ladder  beside  the",
                        "millstones  to  reach  it, and read the last",
                        "page before the light goes.",
                        "",
                        // Spaced out evenly too, but in columns that line up.
                        "Fire   Cure   Life   Bolt   Aero",
                        "Bio    Ice    Slow   Stop   Haste",
                    )
                )

            assertEquals(
                listOf(
                    "The old miller keeps his ledger in the loft above the great wheel, which " +
                        "still turns whenever the river runs high in spring.",
                    "Climb the ladder beside the millstones to reach it, and read the last page " +
                        "before the light goes.",
                    "Fire Cure Life Bolt Aero",
                    "Bio Ice Slow Stop Haste",
                ),
                said(spoken),
            )
        }

    @Test
    fun `a word hyphenated at a line's end is read whole, and marked on both lines`() = runTest {
        val spoken =
            spokenOf(
                listOf(
                    "The ferryman keeps a careful record of every travel-",
                    "ler who crosses the river at dawn, and of the Anglo-",
                    "Saxon names they give him.",
                )
            )

        val read = sentencesOf(spoken).single()

        // Before a capital, the hyphen stays.
        assertEquals(
            "The ferryman keeps a careful record of every traveller who crosses the river at " +
                "dawn, and of the Anglo- Saxon names they give him.",
            read.text.highlight,
        )
        assertEquals(GuideSentence(0, 0, 2, 26), spoken.sentenceOn(read))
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

    private companion object {
        /** The spaces between words, however many. */
        val SPACE = Regex("""\s+""")
    }
}
