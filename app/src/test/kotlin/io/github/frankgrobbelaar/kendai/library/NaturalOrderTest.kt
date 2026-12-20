package io.github.frankgrobbelaar.kendai.library

import kotlin.math.sign
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The order people number things in, which reads two names side by side. */
class NaturalOrderTest {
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
            "x1y2",
            "x1y",
            "x1",
            "1x",
            "ch1/page2.JPG",
            "ch1/page10.jpg",
            "ch2/page1.png",
            "page001.jpg",
            "page1.jpg",
            "Page1.jpg",
            "ß",
            "SS",
            "ss",
            "İ",
            "i",
            "ı",
            "日本語",
            "かな",
        )

    /**
     * Names numbered in other scripts' digits, as fullwidth "２" and Arabic-Indic "٢", in digits
     * that are two chars each, and not.
     */
    private val numbered =
        listOf(
            inDigits(2, zero = BOLD_ZERO),
            inDigits(12, zero = BOLD_ZERO),
            inDigits(9, zero = OSMANYA_ZERO),
            "page${inDigits(3, zero = BOLD_ZERO)}.jpg",
            "\u0662",
            "10",
            "cover",
            "\uff12\u8a71",
            "10\u8a71",
            "\u3042\u3068\u304c\u304d",
            "\u0663",
            "5",
            "\u0660\u0665",
            "7",
            "2",
            "02",
            "\u0968",
            "page\u0662.jpg",
            "page10.jpg",
            "Page2.jpg",
            "page 2.jpg",
            "-",
            " ",
            "a",
            "Z",
            "\u00e4",
            "\u2462",
            "\u200Fpage2.jpg",
            "\u200E10",
            "\u200E",
        )

    @Test
    fun `puts every pair of names in the order it did when it cut each up whole`() {
        // Those it had alike, it now puts the shorter first, then by character.
        val cutting =
            orderByCutting(String.CASE_INSENSITIVE_ORDER).thenBy { it.length }.then(naturalOrder())

        for (a in names) {
            for (b in names) {
                assertEquals("$a, $b", cutting.compare(a, b).sign, NaturalOrder.compare(a, b).sign)
            }
        }
    }

    @Test
    fun `numbers go by their value, and the rest by letter, case aside`() {
        val sorted =
            listOf("page10.jpg", "Page2.jpg", "page1b.jpg", "page1.jpg", "page01a.jpg")
                .sortedWith(NaturalOrder)

        assertEquals(
            listOf("page1.jpg", "page01a.jpg", "page1b.jpg", "Page2.jpg", "page10.jpg"),
            sorted,
        )
    }

    @Test
    fun `marks that show nothing are left out, as a direction mark a name starts with`() {
        val sorted =
            listOf(
                    "page10.jpg",
                    "\u200Fpage2.jpg",
                    "page1.jpg",
                    "Drama",
                    "\u200EComics",
                    "Anthologies",
                )
                .sortedWith(NaturalOrder)

        assertEquals(
            listOf(
                "Anthologies",
                "\u200EComics",
                "Drama",
                "page1.jpg",
                "\u200Fpage2.jpg",
                "page10.jpg",
            ),
            sorted,
        )
        // Names alike without them still have one place each.
        assertTrue(NaturalOrder.compare("\u200Fpage2.jpg", "page2.jpg") != 0)
        assertEquals(
            -NaturalOrder.compare("page2.jpg", "\u200Fpage2.jpg").sign,
            NaturalOrder.compare("\u200Fpage2.jpg", "page2.jpg").sign,
        )
    }

    @Test
    fun `numbers go by their value, whichever script their digits are in`() {
        val eight = inDigits(8, zero = OSMANYA_ZERO)
        val twelve = inDigits(12, zero = BOLD_ZERO)
        val sorted =
            listOf("cover", twelve, "10", "7", eight, "\u0660\u0665", "5", "\u0663", "\u0662")
                .sortedWith(NaturalOrder)

        assertEquals(
            listOf("\u0662", "\u0663", "5", "\u0660\u0665", "7", eight, "10", twelve, "cover"),
            sorted,
        )
    }

    @Test
    fun `is one order however names are numbered`() {
        for (a in numbered) {
            for (b in numbered) {
                val order = NaturalOrder.compare(a, b)
                assertEquals("$a, $b", -NaturalOrder.compare(b, a).sign, order.sign)
                for (c in numbered) {
                    if (order <= 0 && NaturalOrder.compare(b, c) <= 0) {
                        assertTrue("$a, $b, $c", NaturalOrder.compare(a, c) <= 0)
                    }
                }
            }
        }
    }

    @Test
    fun `sorts a comic's pages numbered in different scripts`() {
        val random = Random(1)

        // A sort that finds its order doesn't hold together throws.
        repeat(2_000) {
            val sorted = List(64) { pageName(random) }.sortedWith(NaturalOrder)

            for ((a, b) in sorted.zipWithNext()) {
                assertTrue("$a, $b", NaturalOrder.compare(a, b) <= 0)
            }
        }
    }

    /**
     * A page numbered in ASCII, fullwidth, Arabic-Indic or mathematical bold digits, or one that
     * isn't numbered.
     */
    private fun pageName(random: Random): String {
        val number = random.nextInt(1, 121)
        return when (random.nextInt(5)) {
            0 -> "$number.jpg"
            1 -> inDigits(number, zero = 0xff10) + "\u8a71.jpg"
            2 -> inDigits(number, zero = 0x0660) + ".jpg"
            3 -> inDigits(number, zero = BOLD_ZERO) + ".jpg"
            else -> "\u3042${'a' + random.nextInt(26)}.jpg"
        }
    }
}

/** Mathematical bold "𝟎": its digits are two chars each, a surrogate pair, as Osmanya's are. */
internal const val BOLD_ZERO = 0x1d7ce

/** Osmanya's zero, "𐒠". */
internal const val OSMANYA_ZERO = 0x104a0

/** [number] in the digits that start at [zero], a code point. */
internal fun inDigits(number: Int, zero: Int): String = buildString {
    for (figure in number.toString()) appendCodePoint(zero + (figure - '0'))
}

/**
 * Names in the order people number things, the rest by [letters], as [NaturalOrder] had them when
 * it cut each name up whole by a regular expression at every compare.
 */
internal fun orderByCutting(letters: Comparator<in String>): Comparator<String> {
    val chunks = Regex("\\d+|\\D+")
    return Comparator { a, b ->
        val left = chunks.findAll(a).map { it.value }.toList()
        val right = chunks.findAll(b).map { it.value }.toList()
        for (i in 0 until minOf(left.size, right.size)) {
            val x = left[i]
            val y = right[i]
            val order =
                if (x.first().isDigit() && y.first().isDigit()) {
                    compareValuesBy(x, y, { it.trimStart('0').length }, { it.trimStart('0') })
                } else {
                    letters.compare(x, y)
                }
            if (order != 0) return@Comparator order
        }
        left.size - right.size
    }
}
