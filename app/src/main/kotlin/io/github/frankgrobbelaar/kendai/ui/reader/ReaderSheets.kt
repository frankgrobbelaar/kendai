package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.ui.theme.Washi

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
    val beside = LocalWindowInfo.current.containerDpSize.width >= PANEL_FROM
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
 * [paneTitle]. Back closes it, with [onClose].
 */
@Composable
internal fun SidePanel(
    paneTitle: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = onClose)
    Column(
        modifier =
            modifier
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

/** A window this wide, as a tablet's on its side, has room for a panel beside the page. */
private val PANEL_FROM = 840.dp

/** The panel's width, as on the Tablet guide board. */
private val PANEL_WIDTH = 320.dp
