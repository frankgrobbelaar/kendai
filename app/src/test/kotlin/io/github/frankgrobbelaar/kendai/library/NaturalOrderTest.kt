package io.github.frankgrobbelaar.kendai.library

import kotlin.math.sign
import org.junit.Assert.assertEquals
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

    @Test
    fun `puts every pair of names in the order it did when it cut each up whole`() {
        val cutting = orderByCutting { a, b -> a.compareTo(b, ignoreCase = true) }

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
