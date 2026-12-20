package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.ui.kit.windowAtLeast
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

/**
 * What's open over a reader's page, one of its sheets [S], or [none]. In a window wide enough, as a
 * tablet's on its side, those that [goBeside] open in a panel [beside] the page instead, as on the
 * Tablet guide board, and stay open as the reader goes places from them, until their button, or
 * Back, hides them again.
 */
@Stable
internal class ReaderSheets<S>(
    private val shown: MutableState<S>,
    private val none: S,
    val beside: Boolean,
    private val goBeside: (S) -> Boolean,
) {
    /** What's open, or [none]. */
    val open: S
        get() = shown.value

    /** Whether a panel is open beside the page, which keeps clear of it. */
    val panelOpen: Boolean
        get() = beside && goBeside(open)

    /** Whether what's in the panel beside the page is focused, as its field is. */
    private var focused by mutableStateOf(false)

    /**
     * Whether the panel beside the page has the keys, as its field does while it's focused: the
     * arrows are its then, rather than turning pages.
     */
    val panelHasKeys: Boolean
        get() = panelOpen && focused

    /** Watches whether what's in the panel beside the page, put in this, is focused. */
    val focusWatch: Modifier = Modifier.onFocusChanged { focused = it.hasFocus }

    /** Whether [sheet] is open over the page, as in a window too narrow for a panel beside it. */
    fun over(sheet: S): Boolean = open == sheet && !panelOpen

    /** What's open beside the page, whose button hides it again; or [none]. */
    val panel: S
        get() = if (panelOpen) open else none

    /** Opens [sheet]; or hides it, if it's open beside the page already. */
    fun show(sheet: S) {
        shown.value = if (panelOpen && open == sheet) none else sheet
    }

    /**
     * After the reader goes somewhere from what's open, it closes, and [putAway] can put the bars
     * away too; unless it's beside the page, where it and the bars stay as they are, so its button
     * can hide it.
     */
    fun afterGoing(putAway: () -> Unit = {}) {
        if (panelOpen) return
        close()
        putAway()
    }

    /** Closes what's open, as Back does. */
    fun close() {
        shown.value = none
    }
}

/** A reader's sheets, of which [none] is open to start with, as [ReaderSheets] has them. */
@Composable
internal fun <S : Enum<S>> rememberReaderSheets(
    none: S,
    goBeside: (S) -> Boolean,
): ReaderSheets<S> {
    val shown = rememberSaveable { mutableStateOf(none) }
    val beside = windowAtLeast(PANEL_FROM)
    return remember(shown, beside) { ReaderSheets(shown, none, beside, goBeside) }
}

/**
 * Whether the page keeps clear of the panel beside it: once the panel opens, or closes, and only
 * after [resize] has readied the page for being laid out again at its new width, as a reflowed
 * book's is, which takes the reader back to their place as it is.
 */
@Composable
internal fun rememberPanelRoom(open: Boolean, resize: () -> Unit): Boolean {
    var room by remember { mutableStateOf(open) }
    val resizing by rememberUpdatedState(resize)
    LaunchedEffect(open) {
        if (open != room) {
            resizing()
            room = open
        }
    }
    return room
}

/**
 * The page beside a panel that's [open]: past it, leaving what's at the screen's side there, as the
 * camera can be, for the panel to keep clear of; or with all the width while it's not.
 */
internal fun Modifier.besidePanel(open: Boolean): Modifier =
    if (open) padding(start = PANEL_WIDTH).consumeWindowInsets(PaddingValues(start = PANEL_WIDTH))
    else this

/**
 * Where a panel beside the page keeps clear of Android's bars and the camera: where the bars are
 * even while the reader has put them away, so the panel stays still as they come and go.
 */
@Composable
internal fun panelInsets(): WindowInsets =
    WindowInsets.systemBarsIgnoringVisibility
        .union(WindowInsets.displayCutout)
        .union(WindowInsets.ime)

/**
 * The panel beside the page, as on the Tablet guide board: as high as the reader, in the sheets'
 * colour, keeping clear of Android's bars and the camera at its side, which TalkBack calls its
 * [paneTitle]. Back closes it, with [onClose], the panel following Back's gesture as it goes.
 */
@Composable
internal fun SidePanel(
    paneTitle: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val back = rememberPanelBack(onClose)
    Column(
        modifier =
            modifier
                .goingBack(back)
                .sidePanel()
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .semantics { this.paneTitle = paneTitle }
                .windowInsetsPadding(panelInsets()),
        content = content,
    )
}

/**
 * A panel's room beside the page, with a rule between them; what's at the screen's other side, as
 * the camera can be, isn't the panel's to keep clear of.
 */
@Composable
internal fun Modifier.sidePanel(): Modifier {
    val rule = MaterialTheme.colorScheme.outlineVariant
    val width = Washi.ruleWidth
    val rightToLeft = LocalLayoutDirection.current == LayoutDirection.Rtl
    return width(PANEL_WIDTH)
        .fillMaxHeight()
        .drawWithContent {
            drawContent()
            val x = if (rightToLeft) width.toPx() / 2 else size.width - width.toPx() / 2
            drawLine(rule, Offset(x, 0f), Offset(x, size.height), width.toPx())
        }
        .consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.End))
}

/**
 * How far Android's back gesture has taken a panel beside the page, [rightToLeft] or not, as
 * [rememberPanelBack] follows it.
 */
@Stable
internal class PanelBack(val rightToLeft: Boolean) {
    /** How far the gesture has gone, from 0 to 1, eased as Material eases it. */
    val going = Animatable(0f)

    /** Whether the gesture comes from the screen's edge the panel is at, which stretches it. */
    var fromPanelEdge by mutableStateOf(false)
        private set

    /** Follows the gesture as it's at [event]. */
    suspend fun follow(event: BackEventCompat) {
        fromPanelEdge = (event.swipeEdge == BackEventCompat.EDGE_LEFT) != rightToLeft
        going.snapTo(BACK_EASING.transform(event.progress))
    }
}

/**
 * Back, which closes a panel beside the page, or a page over it, with [onClose]. As Android's back
 * gesture goes, a panel that follows it ([goingBack]) shrinks toward its side, as Material's
 * navigation drawer does, closing as the gesture ends, or growing back if it's given up. In e-ink,
 * where motion smears, it stays as it is till then.
 */
@Composable
internal fun rememberPanelBack(onClose: () -> Unit): PanelBack {
    val rightToLeft = LocalLayoutDirection.current == LayoutDirection.Rtl
    val back = remember(rightToLeft) { PanelBack(rightToLeft) }
    val still = Washi.eink
    val settle = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val scope = rememberCoroutineScope()
    val close by rememberUpdatedState(onClose)
    PredictiveBackHandler { gesture ->
        try {
            gesture.collect { event -> if (!still) back.follow(event) }
            close()
            back.going.snapTo(0f)
        } catch (givenUp: CancellationException) {
            scope.launch { back.going.animateTo(0f, settle) }
            throw givenUp
        }
    }
    return back
}

/**
 * A panel as Android's back gesture takes it, by [back]: shrunk toward its side as far as the
 * gesture has gone, and narrower, or a little wider when the gesture comes from the panel's own
 * edge, by as much as Material's navigation drawer is.
 */
internal fun Modifier.goingBack(back: PanelBack): Modifier = graphicsLayer {
    val going = back.going.value
    if (going > 0f && size.minDimension > 0f) {
        val across = if (back.fromPanelEdge) STRETCH_ACROSS.toPx() else -SHRINK_ACROSS.toPx()
        scaleX = 1f + across * going / size.width
        scaleY = 1f - SHRINK_DOWN.toPx() * going / size.height
        transformOrigin = if (back.rightToLeft) RIGHT_MIDDLE else LEFT_MIDDLE
    }
}

/** How much narrower and shorter a panel gets as Back's gesture goes, as Material's drawer does. */
private val SHRINK_ACROSS = 24.dp
private val SHRINK_DOWN = 48.dp

/** How much wider a panel gets as Back's gesture comes from its own edge, as Material's drawer. */
private val STRETCH_ACROSS = 12.dp

/** The middle of a panel's left side, and of its right, which it shrinks toward. */
private val LEFT_MIDDLE = TransformOrigin(0f, 0.5f)
private val RIGHT_MIDDLE = TransformOrigin(1f, 0.5f)

/** How Material eases the way Back's gesture goes. */
private val BACK_EASING = CubicBezierEasing(0.1f, 0.1f, 0f, 1f)

/** A window this wide, as a tablet's on its side, has room for a panel beside the page. */
private val PANEL_FROM = 840.dp

/** The panel's width, as on the Tablet guide board. */
private val PANEL_WIDTH = 320.dp
