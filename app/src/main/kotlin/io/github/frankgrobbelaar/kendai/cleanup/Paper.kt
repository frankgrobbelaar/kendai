package io.github.frankgrobbelaar.kendai.cleanup

import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Paper made white, by flat-field correction: the paper under a page's ink is found as how light
 * most of each small part of the page is, and each pixel is divided by the paper under it. That
 * takes out yellowed paper, a book's shadow at its spine and uneven light, and the levels are then
 * stretched so the paper comes out pure white and the ink a touch darker.
 */
internal object Paper {
    /**
     * Puts [picture] on white paper, in place, as a page can be most of the memory Android gives
     * kendai; leaves it as it is if its paper can't be told from its ink.
     */
    fun whiten(picture: Picture) {
        val factor = ceil(maxOf(picture.width, picture.height) / MEASURED_SIDE.toFloat()).toInt()
        val small = picture.map { it.shrunk(factor) }
        val grid = Grid.of(small) ?: return
        // Each cell, measured on the small copy, covers this many of the picture's pixels.
        val scale = grid.cell * picture.width.toFloat() / small.width
        picture.planes.forEachIndexed { i, plane -> divide(plane, grid, i, scale) }
    }

    /**
     * Divides [plane] by the paper in [grid]'s plane [index], each cell [scale] pixels across: each
     * pixel by the paper under it alone, so it's done in place.
     */
    private fun divide(plane: Plane, grid: Grid, index: Int, scale: Float) {
        val paper = grid.planes[index]
        val columnFrom = IntArray(plane.width)
        val columnTo = IntArray(plane.width)
        val across = FloatArray(plane.width)
        for (x in 0 until plane.width) {
            val at = ((x + HALF) / scale - HALF).coerceIn(0f, grid.columns - 1f)
            columnFrom[x] = at.toInt()
            columnTo[x] = (columnFrom[x] + 1).coerceAtMost(grid.columns - 1)
            across[x] = at - columnFrom[x]
        }
        val row = FloatArray(grid.columns)
        for (y in 0 until plane.height) {
            val at = ((y + HALF) / scale - HALF).coerceIn(0f, grid.rows - 1f)
            val upper = at.toInt()
            val lower = (upper + 1).coerceAtMost(grid.rows - 1)
            val down = at - upper
            for (c in 0 until grid.columns) {
                row[c] =
                    paper[upper * grid.columns + c] * (1 - down) +
                        paper[lower * grid.columns + c] * down
            }
            val start = y * plane.width
            for (x in 0 until plane.width) {
                val under =
                    (row[columnFrom[x]] * (1 - across[x]) + row[columnTo[x]] * across[x])
                        .coerceAtLeast(1f)
                val level = (plane.levels[start + x].toInt() and BYTE) * WHITE / under
                plane.levels[start + x] =
                    ((level - BLACK_POINT) * STRETCH).roundToInt().coerceIn(0, WHITE).toByte()
            }
        }
    }

    /**
     * How light the paper is in each cell of a grid laid over a picture, for each of its planes:
     * [columns] by [rows] cells, each [cell] pixels of the small copy it was measured on.
     */
    private class Grid(
        val columns: Int,
        val rows: Int,
        val cell: Int,
        val planes: List<FloatArray>,
    ) {
        companion object {
            /**
             * The paper under [picture], a small copy of a page: each cell's is how light its
             * lightest pixels are, those as light as nine in ten of its pixels or lighter, and the
             * cells that are mostly ink, as a big heading's or a photo's are, take their
             * neighbours'. Null if too few cells show paper to go by, or if most are dark, as a
             * dark page's are: dividing by them would make it white.
             */
            fun of(picture: Picture): Grid? {
                val cell = (minOf(picture.width, picture.height) / CELLS).coerceAtLeast(MIN_CELL)
                val columns = ceil(picture.width / cell.toFloat()).toInt()
                val rows = ceil(picture.height / cell.toFloat()).toInt()
                val light = picture.luminance()
                val tops = IntArray(columns * rows)
                val planes = List(picture.planes.size) { FloatArray(columns * rows) }
                for (row in 0 until rows) {
                    for (column in 0 until columns) {
                        val box = cellBox(column, row, cell, light)
                        val top = percentile(histogramOf(light, box), PAPER)
                        tops[row * columns + column] = top
                        picture.planes.forEachIndexed { i, plane ->
                            planes[i][row * columns + column] = meanWhere(plane, light, box, top)
                        }
                    }
                }
                val median = tops.sorted()[tops.size / 2]
                val known = BooleanArray(tops.size) { tops[it] >= median * MOSTLY_INK }
                if (median < DARK_PAPER || known.count { it } < tops.size * LEAST_PAPER) return null
                planes.forEach { fillIn(it, known.copyOf(), columns, rows) }
                planes.forEach { repeat(SMOOTHINGS) { _ -> smooth(it, columns, rows) } }
                return Grid(columns, rows, cell, planes)
            }
        }
    }
}

/** A cell's pixels: from its left and top, up to but not including its right and bottom. */
private class CellBox(val left: Int, val top: Int, val right: Int, val bottom: Int)

private fun cellBox(column: Int, row: Int, cell: Int, plane: Plane) =
    CellBox(
        column * cell,
        row * cell,
        minOf((column + 1) * cell, plane.width),
        minOf((row + 1) * cell, plane.height),
    )

private fun histogramOf(plane: Plane, box: CellBox): IntArray {
    val counts = IntArray(LEVELS)
    for (y in box.top until box.bottom) {
        for (x in box.left until box.right) counts[plane[x, y]]++
    }
    return counts
}

/** The average of [plane] in [box] where [light] is at least [top]. */
private fun meanWhere(plane: Plane, light: Plane, box: CellBox, top: Int): Float {
    var sum = 0L
    var count = 0
    for (y in box.top until box.bottom) {
        for (x in box.left until box.right) {
            if (light[x, y] >= top) {
                sum += plane[x, y]
                count++
            }
        }
    }
    return if (count == 0) WHITE.toFloat() else sum.toFloat() / count
}

/** Gives each cell of [grid] that isn't [known] the average of its known neighbours, outwards. */
private fun fillIn(grid: FloatArray, known: BooleanArray, columns: Int, rows: Int) {
    while (!known.all { it }) {
        val now = known.copyOf()
        for (i in grid.indices) {
            if (known[i]) continue
            var sum = 0f
            var count = 0
            forEachNeighbour(i, columns, rows) { n ->
                if (known[n]) {
                    sum += grid[n]
                    count++
                }
            }
            if (count > 0) {
                grid[i] = sum / count
                now[i] = true
            }
        }
        now.copyInto(known)
    }
}

/** Averages each cell of [grid] with its neighbours, so the paper changes gently. */
private fun smooth(grid: FloatArray, columns: Int, rows: Int) {
    val before = grid.copyOf()
    for (i in grid.indices) {
        var sum = before[i]
        var count = 1
        forEachNeighbour(i, columns, rows) { n ->
            sum += before[n]
            count++
        }
        grid[i] = sum / count
    }
}

private inline fun forEachNeighbour(i: Int, columns: Int, rows: Int, action: (Int) -> Unit) {
    val column = i % columns
    val row = i / columns
    for (r in maxOf(0, row - 1)..minOf(rows - 1, row + 1)) {
        for (c in maxOf(0, column - 1)..minOf(columns - 1, column + 1)) {
            if (r != row || c != column) action(r * columns + c)
        }
    }
}

/** Paper darker than this isn't paper: the page is dark, as a photo or a night scene is. */
internal const val DARK_PAPER = 140

/** The longest side of the copy the paper is measured on, in pixels. */
private const val MEASURED_SIDE = 800

/** About how many cells fit across the page's shorter side. */
private const val CELLS = 32
private const val MIN_CELL = 4

/** How much of a cell is as dark as its paper or darker. */
private const val PAPER = 0.9f

/** How much darker than most cells' paper a cell's can be before it's taken as mostly ink. */
private const val MOSTLY_INK = 0.6f

/** How many cells must show paper for the paper to be told. */
private const val LEAST_PAPER = 0.25f
private const val SMOOTHINGS = 2
private const val HALF = 0.5f

/** The level, once the paper is divided out, that comes out black. */
private const val BLACK_POINT = 10

/** The level, once the paper is divided out, that comes out white: paper is never quite even. */
private const val WHITE_POINT = 235
private const val STRETCH = WHITE.toFloat() / (WHITE_POINT - BLACK_POINT)
