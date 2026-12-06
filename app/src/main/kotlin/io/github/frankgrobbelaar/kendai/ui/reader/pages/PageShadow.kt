package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** A page's shadow, as the boards draw one: how far it's blurred, its colour, how far it drops. */
@Immutable internal class PageShadow(val blur: Dp, val color: Color, val drop: Dp)

/** A PDF's page's shadow on the desk, as the board draws it. */
internal val PAGE_SHADOW = PageShadow(blur = 4.dp, color = Color(0x3326211C), drop = 1.dp)

/** A comic's page's shadow, deeper, on the dark desk. */
internal val COMIC_SHADOW = PageShadow(blur = 20.dp, color = Color(0x80000000), drop = 6.dp)

/**
 * Draws [shadow] behind a page. Compose's dropShadow blurs a picture as big as the page instead,
 * and keeps one for every size a page is drawn at until kendai goes to the background, so a page
 * being zoomed would pile up hundreds of megabytes. This draws the blurred edges as gradients,
 * which cost the same at any size.
 */
internal fun Modifier.pageShadow(shadow: PageShadow): Modifier = drawWithCache {
    val blur = minOf(shadow.blur.toPx(), size.minDimension / 2)
    val parts =
        if (blur > 0f) partsOf(size, blur, shadow.drop.toPx(), shadow.color) else emptyList()
    onDrawBehind { parts.forEach { drawRect(it.brush, it.topLeft, it.size) } }
}

/** The pieces of the shadow of a [page] of that size, blurred [blur] and dropped [drop] pixels. */
private fun partsOf(page: Size, blur: Float, drop: Float, color: Color): List<Part> {
    // From the inside of an edge to the outside, as a Gaussian blur fades.
    val edge = listOf(color, color * DEEP, color * HALF, color * FAINT, color * 0f)
    val left = 0f
    val top = drop
    val right = page.width
    val bottom = page.height + top
    val across = 2 * blur
    val along = Size(page.width - across, across)
    val down = Size(across, page.height - across)
    val corner = Size(across, across)
    return listOf(
        Part(
            Offset(left + blur, top + blur),
            Size(page.width - across, page.height - across),
            SolidColor(color),
        ),
        Part(
            Offset(left + blur, top - blur),
            along,
            Brush.verticalGradient(edge, startY = top + blur, endY = top - blur),
        ),
        Part(
            Offset(left + blur, bottom - blur),
            along,
            Brush.verticalGradient(edge, startY = bottom - blur, endY = bottom + blur),
        ),
        Part(
            Offset(left - blur, top + blur),
            down,
            Brush.horizontalGradient(edge, startX = left + blur, endX = left - blur),
        ),
        Part(
            Offset(right - blur, top + blur),
            down,
            Brush.horizontalGradient(edge, startX = right - blur, endX = right + blur),
        ),
        Part(
            Offset(left - blur, top - blur),
            corner,
            Brush.radialGradient(edge, Offset(left + blur, top + blur), across),
        ),
        Part(
            Offset(right - blur, top - blur),
            corner,
            Brush.radialGradient(edge, Offset(right - blur, top + blur), across),
        ),
        Part(
            Offset(left - blur, bottom - blur),
            corner,
            Brush.radialGradient(edge, Offset(left + blur, bottom - blur), across),
        ),
        Part(
            Offset(right - blur, bottom - blur),
            corner,
            Brush.radialGradient(edge, Offset(right - blur, bottom - blur), across),
        ),
    )
}

/** A piece of a shadow: its middle, an edge or a corner. */
private class Part(val topLeft: Offset, val size: Size, val brush: Brush)

/** [share] of this colour's darkness. */
private operator fun Color.times(share: Float) = copy(alpha = alpha * share)

/**
 * How dark a blurred edge is a quarter, half and three quarters of the way across it: a Gaussian
 * blur's, a standard deviation in, at its middle, and a standard deviation out.
 */
private const val DEEP = 0.84f
private const val HALF = 0.5f
private const val FAINT = 0.16f
