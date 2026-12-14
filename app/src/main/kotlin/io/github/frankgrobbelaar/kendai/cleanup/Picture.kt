package io.github.frankgrobbelaar.kendai.cleanup

import kotlin.math.abs

/**
 * A page's picture as kendai cleans it: one plane for a grey page, or red, green and blue planes
 * for a colour one, all the same size.
 */
class Picture(val planes: List<Plane>) {
    init {
        require(planes.size == 1 || planes.size == COLOURS) { "A picture of ${planes.size} planes" }
        require(planes.all { it.width == planes[0].width && it.height == planes[0].height })
    }

    val width: Int
        get() = planes[0].width

    val height: Int
        get() = planes[0].height

    /** Whether it's grey, with one plane, rather than in colour. */
    val grey: Boolean
        get() = planes.size == 1

    /** How light each pixel looks: a grey picture's own plane, or a colour one's, weighted. */
    fun luminance(): Plane {
        if (grey) return planes[0]
        val (red, green, blue) = planes
        val light = Plane(width, height)
        for (i in light.levels.indices) {
            light.levels[i] =
                lightOf(
                        red.levels[i].toInt() and BYTE,
                        green.levels[i].toInt() and BYTE,
                        blue.levels[i].toInt() and BYTE,
                    )
                    .toByte()
        }
        return light
    }

    /** Each plane changed as [change] says. */
    inline fun map(change: (Plane) -> Plane): Picture = Picture(planes.map(change))

    /**
     * This picture, or one of how light it is alone if hardly any of its pixels are coloured. On
     * whitened paper, that leaves paper that had yellowed grey, as a page in black ink on it is.
     */
    fun plain(): Picture {
        val most = (width.toLong() * height * COLOURED).toLong()
        return if (grey || coloured(most) > most) this else Picture(listOf(luminance()))
    }

    /**
     * This picture, or one of how light it is alone if none of its pixels is coloured: for one
     * whose few coloured pixels may matter, as a signature's, an icon's or a logo's do.
     */
    fun neutral(): Picture = if (grey || coloured(0) > 0) this else Picture(listOf(luminance()))

    /** How many of its pixels are coloured, counting no further than one past [most]. */
    private fun coloured(most: Long): Long {
        val (red, green, blue) = planes
        var coloured = 0L
        for (i in red.levels.indices) {
            val r = red.levels[i].toInt() and BYTE
            val g = green.levels[i].toInt() and BYTE
            val b = blue.levels[i].toInt() and BYTE
            if (maxOf(abs(r - g), abs(g - b), abs(r - b)) > TINT && ++coloured > most) break
        }
        return coloured
    }

    /** Row [y] as Android's colours, 0xFFRRGGBB, into [row]. */
    fun argbRow(y: Int, row: IntArray) {
        val start = y * width
        for (x in 0 until width) {
            val red = planes[0].levels[start + x].toInt() and BYTE
            val green = planes[if (grey) 0 else 1].levels[start + x].toInt() and BYTE
            val blue = planes[if (grey) 0 else 2].levels[start + x].toInt() and BYTE
            row[x] = OPAQUE or (red shl RED_SHIFT) or (green shl GREEN_SHIFT) or blue
        }
    }

    companion object {
        /**
         * The picture [width] by [height] pixels whose [rows] are given one at a time as Android's
         * colours, 0xAARRGGBB, over white where they're see-through: grey if hardly any pixel is
         * coloured, as [plain] says, or only if none is, as [neutral] says, to keep [faintColour].
         */
        fun of(
            width: Int,
            height: Int,
            faintColour: Boolean = false,
            rows: (y: Int, into: IntArray) -> Unit,
        ): Picture {
            val planes = List(COLOURS) { Plane(width, height) }
            val row = IntArray(width)
            for (y in 0 until height) {
                rows(y, row)
                for (x in 0 until width) {
                    val argb = row[x]
                    val alpha = argb ushr ALPHA_SHIFT
                    val i = y * width + x
                    planes[0].levels[i] = onWhite(argb shr RED_SHIFT and BYTE, alpha).toByte()
                    planes[1].levels[i] = onWhite(argb shr GREEN_SHIFT and BYTE, alpha).toByte()
                    planes[2].levels[i] = onWhite(argb and BYTE, alpha).toByte()
                }
            }
            return Picture(planes).let { if (faintColour) it.neutral() else it.plain() }
        }

        /** [level] of a colour [alpha] opaque, over white. */
        private fun onWhite(level: Int, alpha: Int): Int =
            if (alpha == BYTE) level else (level * alpha + WHITE * (BYTE - alpha)) / BYTE
    }
}

/** How light red, green and blue look together, as television has long weighed them. */
internal fun lightOf(red: Int, green: Int, blue: Int): Int =
    (red * RED_WEIGHT + green * GREEN_WEIGHT + blue * BLUE_WEIGHT + WEIGHTS / 2) / WEIGHTS

internal const val COLOURS = 3
private const val RED_WEIGHT = 299
private const val GREEN_WEIGHT = 587
private const val BLUE_WEIGHT = 114
private const val WEIGHTS = 1000
private const val OPAQUE = -0x1000000
private const val ALPHA_SHIFT = 24
private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8

/** How far apart a pixel's red, green and blue are before it counts as coloured. */
internal const val TINT = 24

/** How many of a picture's pixels are coloured before it's a colour picture, not a grey one. */
private const val COLOURED = 0.002
