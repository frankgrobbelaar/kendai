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
import org.readium.navigator.common.InputListener
import org.readium.navigator.common.OverflowController
import org.readium.navigator.common.TapContext
import org.readium.navigator.common.TapEvent
import org.readium.navigator.common.defaultInputListener
import org.readium.r2.shared.ExperimentalReadiumApi

/**
 * Taps on a page, its marks included, for the page's input and decoration listeners both. Readium
 * hands a tap to the [input] listener there is now, which turns the page for a tap at its sides and
 * passes any other on; but it hands a tap on a mark, as on a highlight or the sentence read aloud,
 * to the decoration listener instead, which would leave it neither turning the page nor bringing
 * the bars. So here a tap on a mark goes on to [input] as any other does, turning the page at its
 * sides; elsewhere on a highlight, it opens the highlight. While text is selected, as [selecting]
 * says, a tap only puts the selection away, as Readium has it for taps elsewhere. Readium says the
 * page's size with a tap, but not with one on a mark, so the page tells it by [placing], and where
 * it is in the window too.
 */
@Stable
internal class PageTaps(
    private val input: () -> InputListener,
    private val onPage: HighlightOrPage,
    private val selecting: () -> Boolean,
    private val density: Density,
) : InputListener, DecorationListener<DecorationLocation> {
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

    override fun onTap(event: TapEvent, context: TapContext) = input().onTap(event, context)

    override fun onDecorationActivated(
        event: DecorationListener.OnActivatedEvent<DecorationLocation>
    ) {
        val offset = event.offset ?: return
        if (selecting()) return
        val highlight = event.decoration.id.value.takeIf { event.group == HIGHLIGHTS }
        val viewport = with(density) { size.toSize().toDpSize() }
        onPage.tapping(highlight) { onTap(TapEvent(offset), TapContext(viewport)) }
    }
}

/**
 * A tap on the page that doesn't turn it: one on a highlight opens it by [onHighlight], and any
 * other goes to [taps].
 */
internal class HighlightOrPage(
    private val taps: InputListener,
    private val onHighlight: (String) -> Unit,
) : InputListener {
    private var highlight: String? = null

    /** Makes [tap], which may come back here, as one on the [highlight] with that id, if any. */
    fun tapping(highlight: String?, tap: () -> Unit) {
        this.highlight = highlight
        try {
            tap()
        } finally {
            this.highlight = null
        }
    }

    override fun onTap(event: TapEvent, context: TapContext) {
        val tapped = highlight
        if (tapped != null) onHighlight(tapped) else taps.onTap(event, context)
    }
}

/**
 * The taps on a page [controller] turns, as [PageTaps] has them: a tap that isn't a page turn, a
 * link or on a highlight goes to [taps]; one on a highlight to [onHighlight], with its id. They
 * stay the same taps as the controller comes, so Readium never keeps hold of old ones.
 */
@Composable
internal fun rememberPageTaps(
    controller: OverflowController?,
    taps: InputListener,
    selecting: () -> Boolean,
    onHighlight: (String) -> Unit,
): PageTaps {
    val open by rememberUpdatedState(onHighlight)
    val isSelecting by rememberUpdatedState(selecting)
    val onPage = remember(taps) { HighlightOrPage(taps) { open(it) } }
    val input by rememberUpdatedState(defaultInputListener(controller, fallbackListener = onPage))
    val density = LocalDensity.current
    return remember(onPage, density) {
        PageTaps({ input }, onPage, selecting = { isSelecting() }, density = density)
    }
}
