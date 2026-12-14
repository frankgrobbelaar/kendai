package io.github.frankgrobbelaar.kendai.cleanup

import kotlin.math.abs

/**
 * A dark blob on a page: pixels darker than a threshold that touch, side by side or corner to
 * corner. It spans [left] to [right] and [top] to [bottom], all included; it has [area] pixels, of
 * which [nearEdge] lie near the page's edges, where a scanner's dark borders are; and it [touches]
 * an edge or not.
 */
internal class Blob(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val area: Int,
    val nearEdge: Int,
    val touches: Boolean,
) {
    /**
     * Whether it's a scanner's border, a book's shadow or a punched hole rather than the page's
     * own: it touches the edge, and nearly all of it is close to the edges.
     */
    val border: Boolean
        get() = touches && nearEdge >= area * BORDER_LIKE
}

/** A box of pixels: from [left] and [top] up to, but not including, [right] and [bottom]. */
data class PixelBox(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int
        get() = right - left

    val height: Int
        get() = bottom - top
}

/** Finding the dark blobs on a page, and what they say about it. */
internal object Blobs {
    /**
     * The blobs on [page] darker than [darkerThan], by two-pass connected-component labelling with
     * union-find, the textbook way.
     */
    fun of(page: Plane, darkerThan: Int): List<Blob> {
        val width = page.width
        val labels = IntArray(width * page.height)
        val sets = UnionFind()
        for (y in 0 until page.height) {
            for (x in 0 until width) {
                val i = y * width + x
                if ((page.levels[i].toInt() and BYTE) >= darkerThan) continue
                var label = 0
                // The neighbours already labelled: left, and the three above.
                if (x > 0) label = sets.join(label, labels[i - 1])
                if (y > 0) {
                    if (x > 0) label = sets.join(label, labels[i - width - 1])
                    label = sets.join(label, labels[i - width])
                    if (x < width - 1) label = sets.join(label, labels[i - width + 1])
                }
                labels[i] = if (label == 0) sets.add() else label
            }
        }
        return measured(labels, sets, width, page.height)
    }

    /** Each set of [labels]' extent, area and how much of it is near the edges. */
    private fun measured(labels: IntArray, sets: UnionFind, width: Int, height: Int): List<Blob> {
        val count = sets.size + 1
        val left = IntArray(count) { width }
        val top = IntArray(count) { height }
        val right = IntArray(count) { -1 }
        val bottom = IntArray(count) { -1 }
        val area = IntArray(count)
        val near = IntArray(count)
        val bandX = (width * EDGE).toInt()
        val bandY = (height * EDGE).toInt()
        for (y in 0 until height) {
            val nearY = y < bandY || y >= height - bandY
            for (x in 0 until width) {
                val label = labels[y * width + x]
                if (label == 0) continue
                val root = sets.find(label)
                left[root] = minOf(left[root], x)
                top[root] = minOf(top[root], y)
                right[root] = maxOf(right[root], x)
                bottom[root] = maxOf(bottom[root], y)
                area[root]++
                if (nearY || x < bandX || x >= width - bandX) near[root]++
            }
        }
        return (1 until count)
            .filter { area[it] > 0 }
            .map {
                val touches =
                    left[it] == 0 ||
                        top[it] == 0 ||
                        right[it] == width - 1 ||
                        bottom[it] == height - 1
                Blob(left[it], top[it], right[it], bottom[it], area[it], near[it], touches)
            }
    }

    /**
     * The box the page's own content fills, from [blobs] found on a page [width] by [height]: those
     * of at least [smallest] pixels, as a speck of dust isn't content, that aren't borders. Null if
     * there's none.
     */
    fun contentOf(blobs: List<Blob>, width: Int, height: Int, smallest: Int): PixelBox? {
        val content = blobs.filter { it.area >= smallest && !it.border }
        if (content.isEmpty()) return null
        return PixelBox(
            content.minOf { it.left },
            content.minOf { it.top },
            (content.maxOf { it.right } + 1).coerceAtMost(width),
            (content.maxOf { it.bottom } + 1).coerceAtMost(height),
        )
    }

    /**
     * Whether a page [width] by [height] with [blobs] is blank: its ink, leaving out specks smaller
     * than [smallest] and borders, covers almost none of it, as a page number alone does.
     */
    fun blank(blobs: List<Blob>, width: Int, height: Int, smallest: Int): Boolean =
        blobs.filter { it.area >= smallest && !it.border }.sumOf { it.area.toLong() } <
            width.toLong() * height * BLANK

    /**
     * Where a two-page scan's gutter runs on [page], in pixels across: the column near the middle
     * with the least ink darker than [darkerThan], or the middle itself when ink runs across, as a
     * picture spread over two pages does.
     */
    fun gutterOf(page: Plane, darkerThan: Int): Int {
        val middle = page.width / 2
        val from = (page.width * GUTTER_FROM).toInt()
        val to = (page.width * (1 - GUTTER_FROM)).toInt()
        val inked = IntArray(page.width)
        for (x in from until to) {
            for (y in 0 until page.height) if (page[x, y] < darkerThan) inked[x]++
        }
        val reach = (page.width / SMOOTH_PARTS).coerceAtLeast(1)
        // Ink near a column counts against it, and so does being far from the middle, a little.
        val best =
            (from + reach until to - reach).minByOrNull { x ->
                (x - reach..x + reach).sumOf { inked[it] }.toFloat() / (2 * reach + 1) +
                    abs(x - middle).toFloat() / (middle - from) * page.height * PULL
            } ?: return middle
        val clear =
            (best - reach..best + reach).sumOf { inked[it] } <=
                (2 * reach + 1) * page.height * CLEAR
        return if (clear) best else middle
    }
}

/** Sets of labels, joined as they're found to touch, each known by its smallest label. */
private class UnionFind {
    private var parents = IntArray(INITIAL)

    /** How many labels there are, from 1. */
    var size = 0
        private set

    fun add(): Int {
        size++
        if (size == parents.size) parents = parents.copyOf(size * 2)
        parents[size] = size
        return size
    }

    /** The set [label] is in, by its smallest label, halving the way there as it goes. */
    fun find(label: Int): Int {
        var at = label
        while (parents[at] != at) {
            parents[at] = parents[parents[at]]
            at = parents[at]
        }
        return at
    }

    /** [label] joined with [other], if that's a label; 0 is none. The set they're in, if any. */
    fun join(label: Int, other: Int): Int {
        if (other == 0) return label
        if (label == 0) return find(other)
        val a = find(label)
        val b = find(other)
        if (a != b) parents[maxOf(a, b)] = minOf(a, b)
        return minOf(a, b)
    }

    private companion object {
        const val INITIAL = 1024
    }
}

/** How far in from each edge counts as near it, as a share of the page's width or height. */
private const val EDGE = 0.08f

/** How much of a blob must be near the edges for it to be a border, if it touches one. */
private const val BORDER_LIKE = 0.9f

/** How much of a page its ink covers at most for it to be blank. */
private const val BLANK = 0.0002f

/** How far from either side a gutter can be, as a share of the page's width. */
private const val GUTTER_FROM = 0.38f

/** About how many parts of the page's width a column's ink is averaged over. */
private const val SMOOTH_PARTS = 200

/** How much being at the edge of where a gutter can be counts against it, in ink. */
private const val PULL = 0.01f

/** How little ink, as a share of the page's height, a gutter's columns have at most. */
private const val CLEAR = 0.01f
