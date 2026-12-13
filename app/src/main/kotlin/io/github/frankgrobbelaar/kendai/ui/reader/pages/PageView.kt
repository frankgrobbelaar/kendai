package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.books.PageBox
import io.github.frankgrobbelaar.kendai.books.PageLink
import io.github.frankgrobbelaar.kendai.books.PdfFound
import io.github.frankgrobbelaar.kendai.speech.PdfSentence
import io.github.frankgrobbelaar.kendai.ui.reader.WhitePageMark
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce

/**
 * Page [page]'s picture, as big as fits in [box], once it's drawn. A new page or size starts
 * afresh, so a slot never shows the page that was in it before, as when a spread's pages swap
 * sides.
 */
@Composable
internal fun rememberPicture(pictures: PagePictures, page: Int, box: IntSize): State<Picture?> {
    val picture =
        remember(pictures, page, box) {
            mutableStateOf<Picture?>(pictures.kept(page, box)?.let(Picture::Ready))
        }
    LaunchedEffect(picture) { picture.value = pictures.page(page, box) }
    return picture
}

/**
 * Runs [layOut] once a new layout, made for [state] and [layout], is part of the screen: before the
 * frame that shows it is laid out, so the pages don't show a frame at the old place, and not at all
 * for a composition that's thrown away.
 */
@Composable
internal fun LayOutOnApply(state: Any, layout: Any, layOut: () -> Unit) {
    remember(state, layout) { OnRemembered(layOut) }
}

private class OnRemembered(private val run: () -> Unit) : RememberObserver {
    override fun onRemembered() = run()

    override fun onForgotten() = Unit

    override fun onAbandoned() = Unit
}

/**
 * A page on the screen: its [picture], drawn whole at [base] size and stretched to however big the
 * page is shown, which is [zoom] times that. Once it's zoomed in and has been still a moment, the
 * part of it on the screen is drawn again at the size it's shown, so it's sharp. A PDF's page is
 * white [paper] while it's drawn, and can be drawn sharp at any size, so it's drawn again whenever
 * it's shown bigger than its picture, as a very tall one is; a comic's picture is only as sharp as
 * its scan. Words found on the page that the reader went to, and the sentence being read aloud, are
 * [marks]ed on it. A tap on one of a PDF's [links] follows it, with [onLink] for a link to a page.
 */
@OptIn(FlowPreview::class)
@Composable
internal fun PageView(
    page: Int,
    picture: Picture?,
    base: IntSize,
    zoom: () -> Float,
    pictures: PagePictures,
    paper: Boolean,
    description: String,
    marks: List<PageBox>,
    links: List<PageLink>,
    onLink: (page: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val eink = Washi.eink
    var inView by remember { mutableStateOf<InView?>(null) }
    var sharp by remember(page, base) { mutableStateOf<SharpPart?>(null) }
    val zoomed by rememberUpdatedState(zoom)
    val drawnWidth by rememberUpdatedState((picture as? Picture.Ready)?.image?.width)
    LaunchedEffect(pictures, page, base) {
        snapshotFlow { Triple(zoomed(), inView, drawnWidth) }
            .debounce(STILL_MILLIS)
            .collectLatest { (now, view, drawn) ->
                val stretched = if (paper && drawn != null) base.width * now / drawn else now
                // A part drawn before stays until the next is ready, scaled to fit meanwhile.
                sharp =
                    if (stretched < SHARP_FROM || view == null) null
                    else sharpPart(pictures, page, base, now, view) ?: sharp
            }
    }
    Box(
        modifier =
            modifier
                .semantics { contentDescription = description }
                .onGloballyPositioned { inView = it.inView() }
                .drawBehind {
                    if (paper) drawRect(Color.White)
                    val whole = (picture as? Picture.Ready)?.image
                    if (whole != null) {
                        drawImage(
                            whole,
                            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                            filterQuality = FilterQuality.Medium,
                        )
                    }
                    sharp?.let { drawSharp(it) }
                    for (box in marks) drawMark(box, eink)
                }
    ) {
        if (picture == Picture.Broken) {
            Text(
                text = stringResource(R.string.reader_broken_page),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(16.dp),
            )
        }
        for (link in links) LinkArea(link, onLink)
    }
}

/**
 * Where [link] is drawn on its page, for a tap there to follow it, and for TalkBack to name it: a
 * link to a page of the PDF goes there with [onLink]. A link out of the PDF goes nowhere, as in a
 * book, as kendai never goes online; a tap on it is still the link's, and doesn't turn the page or
 * bring the bars.
 */
@Composable
private fun LinkArea(link: PageLink, onLink: (page: Int) -> Unit) {
    val placed = Modifier.placedOn(link.box)
    when (link) {
        is PageLink.ToPage -> {
            val name = stringResource(R.string.reader_link_to_page, link.page + 1)
            Spacer(
                placed
                    .semantics { contentDescription = name }
                    .clickable(interactionSource = null, indication = null) { onLink(link.page) }
            )
        }
        is PageLink.Out -> {
            val name = stringResource(R.string.reader_link_out, addressOf(link.uri))
            Spacer(
                placed
                    .semantics { contentDescription = name }
                    .pointerInput(Unit) { detectTapGestures() }
            )
        }
    }
}

/** What a link out of the PDF is known by: the site it's on, or the address it writes to. */
private fun addressOf(uri: String): String =
    uri.toUri().let { it.host ?: it.schemeSpecificPart } ?: uri

/** Exactly where [box] is on a page as big as the room given. */
private fun Modifier.placedOn(box: PageBox): Modifier = layout { measurable, constraints ->
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    val left = (box.left * width).roundToInt()
    val top = (box.top * height).roundToInt()
    val right = (box.right * width).roundToInt()
    val bottom = (box.bottom * height).roundToInt()
    val placeable =
        measurable.measure(Constraints.fixed(maxOf(right - left, 1), maxOf(bottom - top, 1)))
    layout(width, height) { placeable.place(left, top) }
}

/** The [part] of the page drawn sharp, over its picture. */
private fun DrawScope.drawSharp(part: SharpPart) {
    val scale = size.width / part.full.width
    drawImage(
        part.image,
        dstOffset =
            IntOffset((part.rect.left * scale).roundToInt(), (part.rect.top * scale).roundToInt()),
        dstSize =
            IntSize(
                (part.rect.width * scale).roundToInt(),
                (part.rect.height * scale).roundToInt(),
            ),
        filterQuality = FilterQuality.Medium,
    )
}

/**
 * Marks the words in [box] as the EPUB reader marks them on a light page: seal soft, multiplied
 * into the page so the words stay as crisp as the rest; in e-ink, underlined in black.
 */
private fun DrawScope.drawMark(box: PageBox, eink: Boolean) {
    val topLeft = Offset(box.left * size.width, box.top * size.height)
    val bottomRight = Offset(box.right * size.width, box.bottom * size.height)
    if (eink) {
        drawLine(
            Color.Black,
            start = Offset(topLeft.x, bottomRight.y),
            end = bottomRight,
            strokeWidth = MARK_LINE.toPx(),
        )
    } else {
        drawRoundRect(
            WhitePageMark,
            topLeft = topLeft,
            size = Size(bottomRight.x - topLeft.x, bottomRight.y - topLeft.y),
            cornerRadius = CornerRadius(MARK_CORNER.toPx()),
            blendMode = BlendMode.Multiply,
        )
    }
}

/** How much of a page is on the screen: its own size, and the part of it in view, in its pixels. */
@Immutable private data class InView(val size: IntSize, val part: Rect)

/** A zoomed page's part drawn sharp: [rect] of the page as if it were [full] in size. */
@Immutable private class SharpPart(val image: ImageBitmap, val full: IntSize, val rect: IntRect)

/** The part of this page that's on the screen, or null if none of it is. */
private fun LayoutCoordinates.inView(): InView? {
    val window = boundsInWindow()
    if (window.width <= 0f || window.height <= 0f || size.width == 0) return null
    return InView(size, Rect(windowToLocal(window.topLeft), windowToLocal(window.bottomRight)))
}

/** The part of the page in [view] drawn at [zoom] times its [base] size. */
private suspend fun sharpPart(
    pictures: PagePictures,
    page: Int,
    base: IntSize,
    zoom: Float,
    view: InView,
): SharpPart? {
    val full = IntSize((base.width * zoom).roundToInt(), (base.height * zoom).roundToInt())
    val scale = full.width.toFloat() / view.size.width
    val rect =
        IntRect(
                floor(view.part.left * scale).toInt(),
                floor(view.part.top * scale).toInt(),
                ceil(view.part.right * scale).toInt(),
                ceil(view.part.bottom * scale).toInt(),
            )
            .intersect(IntRect(0, 0, full.width, full.height))
    if (rect.width <= 0 || rect.height <= 0) return null
    return pictures.part(page, full, rect)?.let { SharpPart(it, full, rect) }
}

/**
 * What's marked on a PDF's pages: the words [found] that the reader went to, and the [sentence]
 * being read aloud, each marked as a book marks them on a light page.
 */
@Immutable
internal data class PageMarks(val found: PdfFound? = null, val sentence: PdfSentence? = null) {
    /** Where the marks on [page] are drawn there. */
    fun on(page: Int): List<PageBox> =
        listOfNotNull(
                found?.takeIf { it.page == page }?.boxes,
                sentence?.takeIf { it.page == page }?.boxes,
            )
            .flatten()
}

/** Exactly [size] in pixels. */
internal fun Modifier.sized(size: IntSize): Modifier = layout { measurable, _ ->
    val placeable = measurable.measure(Constraints.fixed(size.width, size.height))
    layout(size.width, size.height) { placeable.place(0, 0) }
}

/** The underline under words found, in e-ink, and the corners of their mark elsewhere. */
private val MARK_LINE = 2.dp
private val MARK_CORNER = 3.dp

/** How long a zoomed page stays still before its part on the screen is drawn sharp. */
private const val STILL_MILLIS = 150L

/** Stretched this far, a page's picture is too soft, and its part in view is drawn again. */
private const val SHARP_FROM = 1.15f
