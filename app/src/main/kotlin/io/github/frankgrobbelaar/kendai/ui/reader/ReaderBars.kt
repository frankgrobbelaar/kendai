package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.theme.Literata
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners

/**
 * The bar over the page: back, the book and its chapter, the contents and the search, which hide
 * again while they're [contentsOpen] or [searchOpen] beside the page, the bookmark, filled in if
 * the page is [bookmarked], and the appearance, for a book that has one to choose.
 */
@Composable
internal fun ReaderTopBar(
    title: String,
    chapter: String?,
    bookmarked: Boolean,
    onBack: () -> Unit,
    onContents: () -> Unit,
    onSearch: () -> Unit,
    onBookmark: () -> Unit,
    onAppearance: (() -> Unit)?,
    modifier: Modifier = Modifier,
    contentsOpen: Boolean = false,
    searchOpen: Boolean = false,
) {
    KendaiTopBar(
        title = title,
        subtitle = chapter,
        onBack = onBack,
        modifier =
            modifier
                .background(MaterialTheme.colorScheme.background)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                    )
                ),
    ) {
        PanelButton(
            icon = KendaiIcons.Contents,
            open = contentsOpen,
            label = stringResource(R.string.reader_contents),
            hideLabel = stringResource(R.string.reader_hide_contents),
            onClick = onContents,
        )
        SearchButton(open = searchOpen, onClick = onSearch)
        BookmarkButton(bookmarked = bookmarked, onClick = onBookmark)
        if (onAppearance != null) {
            val appearance = stringResource(R.string.reader_appearance)
            IconButton(onClick = onAppearance) {
                // "Aa", as the design draws it; TalkBack says what it opens.
                Text(
                    text = "Aa",
                    fontFamily = Literata,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp,
                    modifier = Modifier.semantics { contentDescription = appearance },
                )
            }
        }
    }
}

/**
 * A button in the bar over the page, showing [icon], which says it opens what it's for, as [label];
 * in the seal while that's [open] beside the page, as the contents on the Tablet guide board, when
 * it hides it, as [hideLabel] says.
 */
@Composable
internal fun PanelButton(
    icon: ImageVector,
    open: Boolean,
    label: String,
    hideLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    IconButton(onClick = onClick, modifier = modifier) {
        Icon(
            icon,
            contentDescription = if (open) hideLabel else label,
            tint = if (open) MaterialTheme.colorScheme.primary else LocalContentColor.current,
        )
    }
}

/** The search's button in the bar over the page, which hides it while it's [open] beside it. */
@Composable
internal fun SearchButton(open: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    PanelButton(
        icon = KendaiIcons.Search,
        open = open,
        label = stringResource(R.string.reader_search),
        hideLabel = stringResource(R.string.reader_hide_search),
        onClick = onClick,
        modifier = modifier,
    )
}

/**
 * The bookmark in the bar over the page: filled in the seal while the page is [bookmarked]. It says
 * it bookmarks the page, or removes the page's bookmark, unless it's told what to say instead, as
 * [bookmarkLabel] and [removeLabel].
 */
@Composable
internal fun BookmarkButton(
    bookmarked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    bookmarkLabel: String = stringResource(R.string.reader_bookmark),
    removeLabel: String = stringResource(R.string.reader_unbookmark),
) {
    IconButton(onClick = onClick, modifier = modifier) {
        if (bookmarked) {
            Icon(
                KendaiIcons.Bookmarked,
                contentDescription = removeLabel,
                tint = MaterialTheme.colorScheme.primary,
            )
        } else {
            Icon(KendaiIcons.Keep, contentDescription = bookmarkLabel)
        }
    }
}

/** What's said under fixed pages, as a comic's: "Left to right · one page". */
@Composable
internal fun directionAndPages(rightToLeft: Boolean, twoPages: Boolean): String =
    stringResource(
        R.string.reader_direction_pages,
        stringResource(
            if (rightToLeft) R.string.reader_right_to_left else R.string.reader_left_to_right
        ),
        stringResource(
            if (twoPages) R.string.reader_two_pages_shown else R.string.reader_one_page_shown
        ),
    )

/**
 * The bar under the page, as on the design's Kit · Page bar: how far through the book, which can be
 * dragged to go elsewhere, the page with a [detail] under it, such as the time left in the chapter,
 * and the book's [actions]. While Settings keeps the screen on for the book, as [screenOn] says,
 * the bar says so too, as on the design's guide boards. A guide's bar [countsLines] for its pages.
 */
@Composable
internal fun PageBar(
    progression: Double,
    page: Int,
    pages: Int,
    detail: String,
    screenOn: Boolean,
    onSeek: (Double) -> Unit,
    modifier: Modifier = Modifier,
    countsLines: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val rule = colors.outlineVariant
    val width = Washi.ruleWidth
    // Where a drag would go, while it's under way.
    var dragging by remember { mutableStateOf<Double?>(null) }
    val shownProgression = dragging ?: progression
    val shownPage = dragging?.let { pageAt(it, pages) } ?: page
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(colors.background)
                .drawBehind { drawLine(rule, Offset.Zero, Offset(size.width, 0f), width.toPx()) }
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
                    )
                )
                .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ProgressRule(
            progression = shownProgression,
            onDrag = { dragging = it },
            onRelease = { target ->
                dragging = null
                onSeek(target)
            },
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            PageAndDetail(
                page = shownPage,
                pages = pages,
                detail = detail,
                screenOn = screenOn,
                countsLines = countsLines,
                modifier = Modifier.weight(1f).padding(end = 6.dp),
            )
            actions()
        }
    }
}

/**
 * The night theme's button on the page bar, which turns night on or back off: a 44 dp tile, as on
 * the design's read-a-book board, the same as the read-aloud one beside it.
 */
@Composable
internal fun NightButton(night: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(if (night) R.string.reader_day else R.string.reader_night)
    Box(
        modifier =
            modifier
                .size(44.dp)
                .clip(WashiCorners.Tile)
                .border(
                    Washi.ruleWidth,
                    MaterialTheme.colorScheme.outlineVariant,
                    WashiCorners.Tile,
                )
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(KendaiIcons.Night, contentDescription = null, modifier = Modifier.size(20.dp))
    }
}

/**
 * A choice on the page bar that's on or off, as on the design's PDF and comic boards: a 44 dp tile,
 * filled with the seal while it's on.
 */
@Composable
internal fun BarToggle(
    icon: ImageVector,
    label: String,
    on: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier =
            modifier
                .size(44.dp)
                .clip(WashiCorners.Tile)
                .background(if (on) colors.primary else Color.Transparent)
                .border(Washi.ruleWidth, colors.outlineVariant, WashiCorners.Tile)
                .toggleable(value = on, role = Role.Switch, onValueChange = onToggle)
                .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (on) colors.onPrimary else colors.onSurface,
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * "Page 214 of 612", or a guide's "Line 1,482 of 9,610" if it [countsLines], what else there is to
 * say under it, and, while [screenOn], a sun saying the screen stays on.
 */
@Composable
private fun PageAndDetail(
    page: Int,
    pages: Int,
    detail: String,
    screenOn: Boolean,
    countsLines: Boolean,
    modifier: Modifier = Modifier,
) {
    val small = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp)
    val ink2 = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier) {
        Text(
            text =
                stringResource(
                    if (countsLines) R.string.reader_line_of else R.string.reader_page,
                    page,
                    pages,
                ),
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = detail,
            style = small,
            color = ink2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (screenOn) {
            Row(
                modifier = Modifier.padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    KendaiIcons.ScreenOn,
                    contentDescription = null,
                    tint = ink2,
                    modifier = Modifier.size(16.dp),
                )
                Text(text = stringResource(R.string.reader_screen_on), style = small, color = ink2)
            }
        }
    }
}

/** How long the rest of the chapter takes to read, for under the page. */
@Composable
internal fun timeLeftIn(minutesLeft: Int): String =
    if (minutesLeft == 0) {
        stringResource(R.string.reader_last_minute)
    } else {
        pluralStringResource(R.plurals.reader_minutes_left, minutesLeft, minutesLeft)
    }

/**
 * How far through the book: a hairline with a 3 dp seal rule along it and a knob at its end. A tap
 * or a drag picks somewhere else in the book; letting go goes there.
 */
@Composable
private fun ProgressRule(
    progression: Double,
    onDrag: (Double) -> Unit,
    onRelease: (Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val rule = colors.outlineVariant
    val seal = colors.primary
    val drag by rememberUpdatedState(onDrag)
    val release by rememberUpdatedState(onRelease)
    val description = stringResource(R.string.reader_how_far)
    Box(
        modifier
            .fillMaxWidth()
            .height(24.dp)
            .semantics {
                contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(progression.toFloat(), 0f..1f)
                setProgress { target ->
                    release(target.toDouble())
                    true
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { offset -> release(fractionOf(offset.x, size.width)) }
            }
            .pointerInput(Unit) {
                var last = 0.0
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        last = fractionOf(offset.x, size.width)
                        drag(last)
                    },
                    onDragEnd = { release(last) },
                    onDragCancel = { release(last) },
                ) { change, _ ->
                    last = fractionOf(change.position.x, size.width)
                    drag(last)
                }
            }
            .drawBehind {
                val middle = size.height / 2
                val end = size.width * progression.toFloat()
                drawLine(rule, Offset(0f, middle), Offset(size.width, middle), 1.dp.toPx())
                drawLine(seal, Offset(0f, middle), Offset(end, middle), 3.dp.toPx())
                drawCircle(seal, radius = 6.dp.toPx(), center = Offset(end, middle))
            }
    )
}

/** In scrolling, a thin rail down the side shows how far through the book the page is. */
@Composable
internal fun ScrollRail(progression: Double, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val rule = colors.outlineVariant
    val seal = colors.primary
    Box(
        modifier
            .fillMaxHeight()
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End)
            )
            .padding(vertical = 20.dp)
            .padding(end = 10.dp)
            .width(3.dp)
            .drawBehind {
                val x = size.width / 2
                drawLine(rule, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                drawLine(
                    seal,
                    Offset(x, 0f),
                    Offset(x, size.height * progression.toFloat()),
                    3.dp.toPx(),
                )
            }
    )
}

private fun fractionOf(x: Float, width: Int): Double =
    if (width == 0) 0.0 else (x / width).toDouble().coerceIn(0.0, 1.0)
