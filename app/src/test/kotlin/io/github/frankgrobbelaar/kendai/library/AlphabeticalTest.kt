package io.github.frankgrobbelaar.kendai.library

import java.text.Collator
import java.text.RuleBasedCollator
import java.util.Locale
import kotlin.math.sign
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    /**
     * A collator that puts circled and superscript numbers, and other scripts' digits, among the
     * digits, "③", "³", Arabic-Indic "٣" and fullwidth "３" as "3", as Android's does and the JVM's
     * doesn't.
     */
    private val likeAndroid: Collator = run {
        val root = (Collator.getInstance(Locale.ROOT) as RuleBasedCollator).rules
        val among =
            (0..9).joinToString(" ") {
                "& $it , ${CIRCLED[it]} , ${SUPERSCRIPT[it]} , ${'\u0660' + it} , ${'\uff10' + it}"
            }
        RuleBasedCollator(root + among).apply { strength = Collator.PRIMARY }
    }

    /**
     * Titles numbered in other scripts' digits, as fullwidth "２" and Arabic-Indic "٣", in circled
     * and superscript numbers, and not.
     */
    private val numbered =
        listOf(
            "③",
            "4",
            "21",
            "²",
            "10",
            "\u0663",
            "5",
            "\u0660\u0665",
            "\uff12 Tales",
            "2 Tales",
            "⓪",
            "0",
            "Vol ③",
            "Vol 4",
            "Vol 21",
            "Vol ²",
            "Vol 10",
            "Vol \u0663",
            "Vol 5",
            "Vol \u0660\u0665",
            "Vol \uff12",
            "Vol 2",
            "Vol 02",
            "Vol 0",
            "Vol ⓪",
            "Vol",
            "Vol cover",
            "③",
            "21",
            "cover",
            "",
            " ",
            "-",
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

    @Test
    fun `numbers go by their value, whichever script their digits are in`() {
        val sorted =
            listOf("Vol 10", "Vol \u0660\u0665", "Vol 5", "Vol \u0663", "Vol \uff12")
                .sortedWith(alphabetical())

        assertEquals(
            listOf("Vol \uff12", "Vol \u0663", "Vol 5", "Vol \u0660\u0665", "Vol 10"),
            sorted,
        )
    }

    @Test
    fun `is one order however titles are numbered, with circled numbers among the digits`() {
        val order = alphabetical(likeAndroid)

        for (a in numbered) {
            for (b in numbered) {
                val ab = order.compare(a, b)
                assertEquals("$a, $b", -order.compare(b, a).sign, ab.sign)
                for (c in numbered) {
                    if (ab <= 0 && order.compare(b, c) <= 0) {
                        assertTrue("$a, $b, $c", order.compare(a, c) <= 0)
                    }
                }
            }
        }
    }

    @Test
    fun `sorts titles numbered in different ways`() {
        val random = Random(1)

        // A sort that finds its order doesn't hold together throws.
        repeat(2_000) {
            val order = alphabetical(likeAndroid)
            val sorted = List(64) { title(random) }.sortedWith(order)

            for ((a, b) in sorted.zipWithNext()) {
                assertTrue("$a, $b", order.compare(a, b) <= 0)
            }
        }
    }

    /**
     * A title that starts with a number in ASCII, fullwidth or Arabic-Indic digits, or circled or
     * superscript, which go only to 9 here.
     */
    private fun title(random: Random): String {
        val number = random.nextInt(1, 30)
        val written =
            when (random.nextInt(5)) {
                0 -> "$number"
                1 -> inDigits(number, zero = '\uff10')
                2 -> inDigits(number, zero = '\u0660')
                3 -> "${CIRCLED[number % 10]}"
                else -> "${SUPERSCRIPT[number % 10]}"
            }
        return "$written Tales"
    }

    private fun inDigits(number: Int, zero: Char): String =
        number.toString().map { zero + (it - '0') }.joinToString("")
}

/** Circled numbers from 0 to 9. */
private const val CIRCLED = "⓪①②③④⑤⑥⑦⑧⑨"

/** Superscript numbers from 0 to 9. */
private const val SUPERSCRIPT = "⁰¹²³⁴⁵⁶⁷⁸⁹"
