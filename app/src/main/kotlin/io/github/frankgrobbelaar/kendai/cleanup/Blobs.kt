package io.github.frankgrobbelaar.kendai.cleanup

import java.util.BitSet
import kotlin.math.abs
import kotlinx.serialization.Serializable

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

    /** How many pixels across it is, its width or its height, whichever is more. */
    val extent: Int
        get() = maxOf(right - left, bottom - top) + 1
}

/** Which pixels of a picture [width] by [height] are marked. */
internal class Mask(val width: Int, val height: Int) {
    private val bits = BitSet(width * height)

    val empty: Boolean
        get() = bits.isEmpty

    operator fun get(x: Int, y: Int): Boolean = bits[y * width + x]

    fun mark(x: Int, y: Int) = bits.set(y * width + x)

    /** Whether any pixel of row [y] is marked from [from] up to, but not including, [to]. */
    fun anyInRow(y: Int, from: Int, to: Int): Boolean {
        val next = bits.nextSetBit(y * width + from)
        return next >= 0 && next < y * width + to
    }

    /** Whether any pixel of column [x] is marked from [from] up to, but not including, [to]. */
    fun anyInColumn(x: Int, from: Int, to: Int): Boolean = (from until to).any { this[x, it] }

    /** This mask grown by a pixel all round, to cover the soft edge of what it marks. */
    fun grown(): Mask {
        val grown = Mask(width, height)
        var i = bits.nextSetBit(0)
        while (i >= 0) {
            val x = i % width
            val y = i / width
            for (ny in maxOf(0, y - 1)..minOf(height - 1, y + 1)) {
                for (nx in maxOf(0, x - 1)..minOf(width - 1, x + 1)) grown.mark(nx, ny)
            }
            i = bits.nextSetBit(i + 1)
        }
        return grown
    }
}

/**
 * The [blobs] on a page [width] by [height], and which each pixel is part of: [labels] holds the
 * index of its blob plus one, or 0 for a pixel in none.
 */
internal class Labelling(
    val width: Int,
    val height: Int,
    private val labels: IntArray,
    val blobs: List<Blob>,
) {
    /** The pixels of the blobs [chosen] says. */
    fun maskOf(chosen: (Blob) -> Boolean): Mask {
        val mask = Mask(width, height)
        val wanted = BooleanArray(blobs.size) { chosen(blobs[it]) }
        for (i in labels.indices) {
            if (labels[i] > 0 && wanted[labels[i] - 1]) mask.mark(i % width, i / width)
        }
        return mask
    }
}

/** A box of pixels: from [left] and [top] up to, but not including, [right] and [bottom]. */
@Serializable
data class PixelBox(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int
        get() = right - left

    val height: Int
        get() = bottom - top

    /** The box round this and [other]. */
    fun union(other: PixelBox) =
        PixelBox(
            minOf(left, other.left),
            minOf(top, other.top),
            maxOf(right, other.right),
            maxOf(bottom, other.bottom),
        )
}

/** Finding the dark blobs on a page, and what they say about it. */
internal object Blobs {
    /**
     * The blobs on [page] darker than [darkerThan], as [labelled] finds them, those up to [bandX]
     * pixels from its left or right edge, or [bandY] from its top or bottom, near the edges.
     */
    fun of(
        page: Plane,
        darkerThan: Int,
        bandX: Int = edgeBand(page.width),
        bandY: Int = edgeBand(page.height),
    ): List<Blob> = labelled(page, darkerThan, bandX, bandY).blobs

    /**
     * The blobs on [page] darker than [darkerThan], and which each pixel is part of, by two-pass
     * connected-component labelling with union-find, the textbook way. Those up to [bandX] pixels
     * from its left or right edge, or [bandY] from its top or bottom, are near the edges.
     */
    fun labelled(
        page: Plane,
        darkerThan: Int,
        bandX: Int = edgeBand(page.width),
        bandY: Int = edgeBand(page.height),
    ): Labelling {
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
        return measured(labels, sets, page, bandX, bandY)
    }

    /** How far in from an edge of a page [size] pixels across counts as near it. */
    fun edgeBand(size: Int): Int = (size * EDGE).toInt()

    /**
     * Each set of [labels]' extent, area and how much of it is up to [bandX] pixels from the left
     * or right of [page], or [bandY] from its top or bottom; and [labels] made each pixel's blob.
     */
    private fun measured(
        labels: IntArray,
        sets: UnionFind,
        page: Plane,
        bandX: Int,
        bandY: Int,
    ): Labelling {
        val width = page.width
        val height = page.height
        val count = sets.size + 1
        val left = IntArray(count) { width }
        val top = IntArray(count) { height }
        val right = IntArray(count) { -1 }
        val bottom = IntArray(count) { -1 }
        val area = IntArray(count)
        val near = IntArray(count)
        for (y in 0 until height) {
            val nearY = y < bandY || y >= height - bandY
            for (x in 0 until width) {
                val label = labels[y * width + x]
                if (label == 0) continue
                val root = sets.find(label)
                labels[y * width + x] = root
                left[root] = minOf(left[root], x)
                top[root] = minOf(top[root], y)
                right[root] = maxOf(right[root], x)
                bottom[root] = maxOf(bottom[root], y)
                area[root]++
                if (nearY || x < bandX || x >= width - bandX) near[root]++
            }
        }
        val roots = (1 until count).filter { area[it] > 0 }
        val blobs = roots.map {
            val touches =
                left[it] == 0 || top[it] == 0 || right[it] == width - 1 || bottom[it] == height - 1
            Blob(left[it], top[it], right[it], bottom[it], area[it], near[it], touches)
        }
        val index = IntArray(count)
        roots.forEachIndexed { i, root -> index[root] = i + 1 }
        for (i in labels.indices) labels[i] = index[labels[i]]
        return Labelling(width, height, labels, blobs)
    }

    /**
     * The box the page's own content fills, from [blobs] found on a page [width] by [height]: those
     * more than [speck] pixels across, as dust isn't content, that aren't borders. Null if there's
     * none.
     */
    fun contentOf(blobs: List<Blob>, width: Int, height: Int, speck: Int): PixelBox? {
        val content = blobs.filter { it.extent > speck && !it.border }
        if (content.isEmpty()) return null
        return PixelBox(
            content.minOf { it.left },
            content.minOf { it.top },
            (content.maxOf { it.right } + 1).coerceAtMost(width),
            (content.maxOf { it.bottom } + 1).coerceAtMost(height),
        )
    }

    /**
     * Whether a page [width] by [height] with [blobs] is blank: leaving out its borders, its marks
     * cover almost none of it, as a page number alone does, and its dust little of it. Dust is a
     * blob no more than [dust] pixels across lying alone or in a pair, as specks are strewn; three
     * or more blobs each within [near] pixels of the next are letters, in a word or a line, however
     * small, and count as marks, as bigger blobs do.
     */
    fun blank(blobs: List<Blob>, width: Int, height: Int, dust: Int, near: Int): Boolean {
        val own = blobs.filterNot { it.border }
        val inWords = inWords(own, near)
        var marks = 0L
        var specks = 0L
        own.forEachIndexed { i, blob ->
            if (blob.extent > dust || inWords[i]) marks += blob.area else specks += blob.area
        }
        val area = width.toLong() * height
        return marks < area * BLANK && specks < area * DUST
    }

    /**
     * Which of [blobs] lie in a cluster of [WORD] or more, each within [near] pixels of the next,
     * across and down, as letters lie in words and lines and specks seldom do.
     */
    private fun inWords(blobs: List<Blob>, near: Int): BooleanArray {
        val sets = UnionFind()
        repeat(blobs.size) { sets.add() }
        // Taken from left to right, a blob need only be compared with those starting near its end.
        val order = blobs.indices.sortedBy { blobs[it].left }
        for (at in order.indices) {
            val blob = blobs[order[at]]
            var next = at + 1
            while (next < order.size && blobs[order[next]].left - blob.right - 1 <= near) {
                val other = blobs[order[next]]
                if (maxOf(blob.top, other.top) - minOf(blob.bottom, other.bottom) - 1 <= near) {
                    sets.join(order[at] + 1, order[next] + 1)
                }
                next++
            }
        }
        val sizes = IntArray(blobs.size + 1)
        for (i in blobs.indices) sizes[sets.find(i + 1)]++
        return BooleanArray(blobs.size) { sizes[sets.find(it + 1)] >= WORD }
    }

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

/** How much of a page its marks cover at most for it to be blank: a page number's worth. */
private const val BLANK = 0.0001f

/** How much of a page its dust covers at most for it to be blank: a dusty scan's. */
private const val DUST = 0.005f

/** How many blobs together are letters in a word, at least: two specks of dust can lie close. */
private const val WORD = 3

/** How far from either side a gutter can be, as a share of the page's width. */
private const val GUTTER_FROM = 0.38f

/** About how many parts of the page's width a column's ink is averaged over. */
private const val SMOOTH_PARTS = 200

/** How much being at the edge of where a gutter can be counts against it, in ink. */
private const val PULL = 0.01f

/** How little ink, as a share of the page's height, a gutter's columns have at most. */
private const val CLEAR = 0.01f
