package io.github.frankgrobbelaar.kendai.ui.reader.guide

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp

/**
 * How far a guide is zoomed in, and how far across it the screen is. A guide fits the screen's
 * width until it's pinched; zoomed in, its lines don't wrap to the screen, and the guide pans
 * sideways as one block, so its tables and pictures drawn in symbols stay as they were drawn.
 */
@Stable
internal class GuideZoom(size: Float?, pan: Float = 0f) {
    /** The size of type the reader zoomed to, in sp; null while the guide fits the width. */
    var size by mutableStateOf(size)
        private set

    /** How far across the guide the screen's left edge is, in pixels. */
    var pan by mutableFloatStateOf(pan)
        private set

    /**
     * The guide as it's set now, which zooming and panning start from, once it's set. Set at a new
     * size, it's panned to keep the column a pinch zooms on under the fingers.
     */
    var layout: GuideLayout? = null
        set(value) {
            field = value
            val kept = anchor
            if (value != null && kept != null && value.size != kept.size) {
                pan = (value.start + kept.column * value.column - kept.x).coerceIn(0f, value.reach)
                anchor = null
            }
        }

    /** The column a pinch zooms on, to keep where it is once the guide is set at its new size. */
    private var anchor: Anchor? = null

    /** Pans the guide as it's dragged sideways. */
    val panning = ScrollableState(::panBy)

    /**
     * Zooms in by [factor], or out for less than 1, from the size that fits the width up to the
     * largest, keeping what's [focus] pixels across the screen where it is. A pinch zooms many
     * times before the guide is set again, each from the size the one before asked for.
     */
    fun zoomBy(factor: Float, focus: Float, density: Density) {
        val layout = layout ?: return
        val from =
            size?.let { with(density) { it.sp.toPx() } }?.coerceIn(layout.fitted, layout.largest)
        val to = ((from ?: layout.fitted) * factor).coerceIn(layout.fitted, layout.largest)
        if (to == (from ?: layout.fitted)) return
        anchor =
            Anchor(column = (pan + focus - layout.start) / layout.column, x = focus, layout.size)
        size = if (to <= layout.fitted * FITS) null else with(density) { to.toSp().value }
    }

    /** Pans by [by] pixels, no further than the guide reaches past the screen; says how far. */
    fun panBy(by: Float): Float {
        val reach = layout?.reach ?: 0f
        val from = pan.coerceAtMost(reach)
        pan = (from + by).coerceIn(0f, reach)
        return pan - from
    }

    /**
     * Pans most of a screen to the right, or back to the left, at once, as a swipe does in e-ink;
     * false if the guide fits the screen, and doesn't pan.
     */
    fun panScreen(right: Boolean): Boolean {
        val layout = layout?.takeIf { it.reach > 0f } ?: return false
        val by = layout.screen * MOST_OF_A_SCREEN
        panBy(if (right) by else -by)
        return true
    }

    /**
     * The guide's [column], counting from its first, [x] pixels across the screen, as the guide was
     * set at [size] pixels.
     */
    private class Anchor(val column: Float, val x: Float, val size: Float)

    companion object {
        /** Keeps the zoom as the phone turns, and while Android stops kendai in the background. */
        val saver =
            listSaver<GuideZoom, Float>(
                save = { listOf(it.size ?: 0f, it.pan) },
                restore = { (size, pan) -> GuideZoom(size.takeIf { it > 0f }, pan) },
            )

        /** As near to the size that fits as this counts as fitting. */
        private const val FITS = 1.01f
        private const val MOST_OF_A_SCREEN = 0.9f
    }
}

/** A guide's zoom, at [size] in sp as it opens, or fitting the width if that's null. */
@Composable
internal fun rememberGuideZoom(size: Float?): GuideZoom =
    rememberSaveable(saver = GuideZoom.saver) { GuideZoom(size) }
