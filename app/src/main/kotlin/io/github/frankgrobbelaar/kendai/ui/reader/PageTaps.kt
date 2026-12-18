@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toSize
import org.readium.navigator.common.DecorationListener
import org.readium.navigator.common.DecorationLocation
import org.readium.navigator.common.HyperlinkListener
import org.readium.navigator.common.InputListener
import org.readium.navigator.common.LinkContext
import org.readium.navigator.common.OverflowController
import org.readium.navigator.common.TapContext
import org.readium.navigator.common.TapEvent
import org.readium.navigator.common.defaultInputListener
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.Url

/**
 * Taps on a page, its marks and links included, for the page's input, decoration and link
 * listeners. Readium hands a tap to the [input] listener there is now, which turns the page for a
 * tap at its sides and passes any other on; but it hands a tap on a mark to the decoration listener
 * instead. A tap on a highlight opens it by [onHighlight], with its id, wherever it is on the page,
 * its sides too; a tap on another mark, as on the sentence read aloud, goes on to [input] as any
 * other tap does. Readium finds links before marks, so a link in a highlight still goes where it
 * points, by [links]. While the [selection] holds taps, a tap, a link's too, only puts the
 * selection away, by [onHold]. Readium says the page's size with a tap, but not with one on a mark,
 * so the page tells it by [placing], and where it is in the window too.
 */
@Stable
internal class PageTaps(
    private val input: () -> InputListener,
    private val links: () -> HyperlinkListener,
    private val selection: TextSelection,
    private val onHighlight: (String) -> Unit,
    private val onHold: () -> Unit,
    private val density: Density,
) : InputListener, DecorationListener<DecorationLocation>, HyperlinkListener {
    private var size = IntSize.Zero
    private var corner = Offset.Zero

    /** Tells the taps the page's size and where it is, as it's laid out. */
    val placing: Modifier = Modifier.onPlaced {
        size = it.size
        corner = it.positionInWindow()
    }

    /** A box on the page, in dp from its corner, in pixels from the window's corner. */
    fun onScreen(box: DpRect): Rect =
        with(density) {
            Rect(box.left.toPx(), box.top.toPx(), box.right.toPx(), box.bottom.toPx())
                .translate(corner)
        }

    /** How far down the page a [box] on it starts, in dp from its corner: from 0 to 1. */
    fun downThePage(box: DpRect): Double {
        if (size.height <= 0) return 0.0
        val top = with(density) { box.top.toPx() }
        return (top / size.height).toDouble().coerceIn(0.0, 1.0)
    }

    override fun onTap(event: TapEvent, context: TapContext) {
        if (!held()) input().onTap(event, context)
    }

    override fun onDecorationActivated(
        event: DecorationListener.OnActivatedEvent<DecorationLocation>
    ) {
        if (held()) return
        if (event.group == HIGHLIGHTS) {
            onHighlight(event.decoration.id.value)
        } else {
            val offset = event.offset ?: return
            val viewport = with(density) { size.toSize().toDpSize() }
            input().onTap(TapEvent(offset), TapContext(viewport))
        }
    }

    override fun onReadingOrderLinkActivated(url: Url, context: LinkContext?) {
        if (!held()) links().onReadingOrderLinkActivated(url, context)
    }

    override fun onNonLinearLinkActivated(url: Url, context: LinkContext?) {
        if (!held()) links().onNonLinearLinkActivated(url, context)
    }

    override fun onExternalLinkActivated(url: AbsoluteUrl, context: LinkContext?) {
        if (!held()) links().onExternalLinkActivated(url, context)
    }

    /**
     * Whether the selection holds a tap, which then only puts it away. The page clears the
     * selection a tap on it lands beside, but each of two fixed-layout pages side by side is in a
     * frame of its own, and a tap on the other page leaves it selected.
     */
    private fun held(): Boolean {
        if (!selection.holdsTaps) return false
        onHold()
        return true
    }
}

/**
 * The taps on a page [controller] turns, as [PageTaps] has them: a tap that isn't a page turn, a
 * link or on a highlight goes to [taps], and a link to [links]; one on a highlight to
 * [onHighlight], with its id. While the [selection] holds taps, a tap only puts it away, by
 * [onHold]. They stay the same taps as the controller comes, so Readium never keeps hold of old
 * ones.
 */
@Composable
internal fun rememberPageTaps(
    controller: OverflowController?,
    taps: InputListener,
    links: HyperlinkListener,
    selection: TextSelection,
    onHold: () -> Unit,
    onHighlight: (String) -> Unit,
): PageTaps {
    val open by rememberUpdatedState(onHighlight)
    val hold by rememberUpdatedState(onHold)
    // Readium's own sides are 30% too; kendai's every reader shares one.
    val input by
        rememberUpdatedState(
            defaultInputListener(
                controller,
                fallbackListener = taps,
                horizontalEdgeThresholdPercent = SIDE_SHARE.toDouble(),
            )
        )
    val jumps by rememberUpdatedState(links)
    val density = LocalDensity.current
    return remember(selection, density) {
        PageTaps(
            input = { input },
            links = { jumps },
            selection = selection,
            onHighlight = { open(it) },
            onHold = { hold() },
            density = density,
        )
    }
}
