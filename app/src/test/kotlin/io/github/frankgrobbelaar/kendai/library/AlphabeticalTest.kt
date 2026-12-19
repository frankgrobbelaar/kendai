package io.github.frankgrobbelaar.kendai.library

import java.text.Collator
import kotlin.math.sign
import org.junit.Assert.assertEquals
import org.junit.Test

/** The order people look titles and names up in, which keeps what it works out for each name. */
class AlphabeticalTest {
    /** The order before it kept anything: each name cut up and collated at every compare. */
    private val unkept =
        orderByCutting(Collator.getInstance().apply { strength = Collator.PRIMARY })
            .then(NaturalOrder)

    private val names =
        listOf(
            "",
            " ",
            "a",
            "A",
            "á",
            "a-b",
            "a b",
            "Émile",
            "emile",
            "Emily",
            "Eagle",
            "Zed",
            "z",
            "10",
            "9",
            "010",
            "0",
            "00",
            "Volume 2",
            "Volume 10",
            "Volume 02",
            "volume 2",
            "Vol. 2a",
            "Vol. 2B",
            "2 Fast",
            "Book 1 Part 2",
            "Book 1 Part 10",
            "Book 01 Part 2",
            "Łódź",
            "Straße",
            "strasse",
            "The Hound",
            "the hound",
            "Ünder",
            "x1y2",
            "x1y",
            "x1",
            "1x",
            "日本語",
            "かな",
            "カナ",
        )

    @Test
    fun `puts every pair of names in the order it did before it kept anything`() {
        val kept = alphabetical()

        // Twice over, so what it kept answers as what it just worked out did.
        repeat(2) {
            for (a in names) {
                for (b in names) {
                    assertEquals("$a, $b", unkept.compare(a, b).sign, kept.compare(a, b).sign)
                }
            }
        }
    }

    @Test
    fun `sorts accents and case in with their letters, and numbers by their value`() {
        val sorted =
            listOf("Volume 10", "Zed", "Émile", "Volume 2", "eagle", "Emily", "Volume 02")
                .sortedWith(alphabetical())

        assertEquals(
            listOf("eagle", "Émile", "Emily", "Volume 2", "Volume 02", "Volume 10", "Zed"),
            sorted,
        )
    }
}
