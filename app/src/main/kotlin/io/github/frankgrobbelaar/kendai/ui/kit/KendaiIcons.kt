package io.github.frankgrobbelaar.kendai.ui.kit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import kotlin.math.max

/**
 * Kendai's icons: thin rounded lines, from the same paths as the design canvas's kit, drawn 2 dp
 * wide in e-ink.
 */
object KendaiIcons {
    val Library: ImageVector
        @Composable @ReadOnlyComposable get() = library.drawn

    private val library =
        line(
            "library",
            "M3.5 5.5h6a2.5 2.5 0 0 1 2.5 2.5v11.5a2 2 0 0 0-2-2H3.5zM20.5 5.5h-6A2.5 2.5 0 0 0 " +
                "12 8v11.5a2 2 0 0 1 2-2h6.5z",
        )

    val Jobs: ImageVector
        @Composable @ReadOnlyComposable get() = jobs.drawn

    private val jobs = line("jobs", DOWN)

    /** Keep offline, drawn as the Jobs tab is: an arrow down onto the phone. */
    val KeepOffline: ImageVector
        @Composable @ReadOnlyComposable get() = keepOffline.drawn

    private val keepOffline = line("keep-offline", DOWN)

    /** Download, as a language for reading text is: the same arrow down onto the phone. */
    val Download: ImageVector
        @Composable @ReadOnlyComposable get() = download.drawn

    private val download = line("download", DOWN)

    val Folder: ImageVector
        @Composable @ReadOnlyComposable get() = folder.drawn

    private val folder = line("folder", FOLDER)

    /** A folder with a plus: into a group, as well as any others. */
    val AddToGroup: ImageVector
        @Composable @ReadOnlyComposable get() = addToGroup.drawn

    private val addToGroup = line("add-to-group", "${FOLDER}M12 11v5M9.5 13.5h5")

    /** A folder with an arrow into it: into a group, out of where it was. */
    val MoveToGroup: ImageVector
        @Composable @ReadOnlyComposable get() = moveToGroup.drawn

    private val moveToGroup = line("move-to-group", "${FOLDER}M9 13.5h6M13 11.5l2 2-2 2")

    /** A pin: shown on Home. */
    val Pin: ImageVector
        @Composable @ReadOnlyComposable get() = pin.drawn

    private val pin = line("pin", "M9 4h6l-1 5 3 3H7l3-3zM12 12v8")

    /** A pencil: rename. */
    val Rename: ImageVector
        @Composable @ReadOnlyComposable get() = rename.drawn

    private val rename = line("rename", "M5 19l1-4L15.5 5.5a2.1 2.1 0 0 1 3 3L9 18z")

    /** A letter and a text cursor: rename a file. */
    val RenameFile: ImageVector
        @Composable @ReadOnlyComposable get() = renameFile.drawn

    private val renameFile =
        line("rename-file", "M4 18l4-11 4 11M5.5 14h5M15.5 6h4M17.5 6v12M15.5 18h4")

    /** A page over another: move or copy a file. */
    val MoveOrCopy: ImageVector
        @Composable @ReadOnlyComposable get() = moveOrCopy.drawn

    private val moveOrCopy = line("move-or-copy", "M9 9h10v10H9zM5 15V5h10")

    /** A bin: delete. */
    val Delete: ImageVector
        @Composable @ReadOnlyComposable get() = delete.drawn

    private val delete = line("delete", "M5 7h14M10 7V4.5h4V7M7 7l1 12.5h8L17 7")

    val Chevron: ImageVector
        @Composable @ReadOnlyComposable get() = chevron.drawn

    private val chevron = line("chevron", "M9 6l6 6-6 6")

    /** Sort and view: lines shorter and shorter. */
    val Sort: ImageVector
        @Composable @ReadOnlyComposable get() = sort.drawn

    private val sort = line("sort", "M4 7h16M4 12h11M4 17h6")

    /** A chevron pointing down: a menu of choices opens under it. */
    val Dropdown: ImageVector
        @Composable @ReadOnlyComposable get() = dropdown.drawn

    private val dropdown = line("dropdown", "M6 9l6 6 6-6")

    /** Up, as moving something up a list. */
    val Up: ImageVector
        @Composable @ReadOnlyComposable get() = up.drawn

    private val up = line("up", "M6 15l6-6 6 6")

    val Back: ImageVector
        @Composable @ReadOnlyComposable get() = back.drawn

    private val back = line("back", "M19 12H5M11 6l-6 6 6 6")

    /** A folder with a tick: only the folders you choose. */
    val FolderChosen: ImageVector
        @Composable @ReadOnlyComposable get() = folderChosen.drawn

    private val folderChosen = line("folder-chosen", "${FOLDER}M9 13.6l2.2 2.2 4.3-4.3")

    /** A shield with a tick: nothing is sent anywhere. */
    val Private: ImageVector
        @Composable @ReadOnlyComposable get() = private.drawn

    private val private =
        line(
            "private",
            "M12 3.5l7 3v5.2c0 4.3-2.9 7.4-7 8.8-4.1-1.4-7-4.5-7-8.8V6.5zM9 12l2.2 2.2 4.3-4.2",
        )

    val Check: ImageVector
        @Composable @ReadOnlyComposable get() = check.drawn

    private val check = line("check", "M5 12.5l4.5 4.5L19 7.5", width = 2.4f)

    /** A job's tick once it's done, a little lighter than a chosen book's. */
    val Done: ImageVector
        @Composable @ReadOnlyComposable get() = done.drawn

    private val done = line("done", "M5 12.5l4.5 4.5L19 7.5", width = 2f)

    /** Mark finished: the tick in the actions' own weight. */
    val MarkFinished: ImageVector
        @Composable @ReadOnlyComposable get() = markFinished.drawn

    private val markFinished = line("mark-finished", "M5 12.5l4.5 4.5L19 7.5")

    /** A tick in a circle: synced. */
    val Synced: ImageVector
        @Composable @ReadOnlyComposable get() = synced.drawn

    private val synced =
        line("synced", "M12 3.5a8.5 8.5 0 1 1 0 17 8.5 8.5 0 0 1 0-17zM8.5 12.5l2.5 2.5 4.5-5")

    /** A star: a favourite. */
    val Favourite: ImageVector
        @Composable @ReadOnlyComposable get() = favourite.drawn

    private val favourite =
        line("favourite", "M12 4l2.4 5 5.4.7-4 3.7 1 5.4-4.8-2.6-4.8 2.6 1-5.4-4-3.7 5.4-.7z")

    /** An eye struck through: hide. */
    val Hide: ImageVector
        @Composable @ReadOnlyComposable get() = hide.drawn

    private val hide =
        line(
            "hide",
            "M3.5 12c2-3.5 5-5.5 8.5-5.5s6.5 2 8.5 5.5c-2 3.5-5 5.5-8.5 5.5S5.5 15.5 3.5 12" +
                "zM12 9.5a2.5 2.5 0 1 1 0 5 2.5 2.5 0 0 1 0-5zM4.5 4.5l15 15",
        )

    val Close: ImageVector
        @Composable @ReadOnlyComposable get() = close.drawn

    private val close = line("close", "M6 6l12 12M18 6L6 18")

    val Pause: ImageVector
        @Composable @ReadOnlyComposable get() = pause.drawn

    private val pause = line("pause", "M8.5 5.5v13M15.5 5.5v13", width = 1.8f)

    val Resume: ImageVector by lazy { filled("resume", "M8 5.5v13l10-6.5z") }

    /** Read-aloud's previous sentence: back to a bar. */
    val Previous: ImageVector
        @Composable @ReadOnlyComposable get() = previous.drawn

    private val previous = line("previous", "M6.5 6v12M18 6.5v11L9.5 12z")

    /** Read-aloud's next sentence: on to a bar. */
    val Next: ImageVector
        @Composable @ReadOnlyComposable get() = next.drawn

    private val next = line("next", "M17.5 6v12M6 6.5v11l8.5-5.5z")

    /** The sleep timer's clock. */
    val Timer: ImageVector
        @Composable @ReadOnlyComposable get() = timer.drawn

    private val timer = line("timer", "M12 8v4l2.5 2.5M12 4a8 8 0 1 1 0 16 8 8 0 0 1 0-16z")

    /** Hearing a voice first: a speaker and its sound. */
    val Listen: ImageVector
        @Composable @ReadOnlyComposable get() = listen.drawn

    private val listen =
        line(
            "listen",
            "M4.5 9.5h3L12 5.5v13l-4.5-4h-3zM15.5 9a4 4 0 0 1 0 6M18 6.5a7.5 7.5 0 0 1 0 11",
        )

    /** A job card's Cancel, drawn as its Pause is. */
    val Cancel: ImageVector
        @Composable @ReadOnlyComposable get() = cancel.drawn

    private val cancel = line("cancel", "M6 6l12 12M18 6L6 18", width = 1.8f)

    /** Two turning arrows: a book made into another format. */
    val Convert: ImageVector
        @Composable @ReadOnlyComposable get() = convert.drawn

    private val convert =
        line(
            "convert",
            "M5 9.5A7 7 0 0 1 17.5 6.5M19 4v4.5h-4.5M19 14.5A7 7 0 0 1 6.5 17.5M5 20v-4.5h4.5",
        )

    /** A bookmark, for what a book keeps: its place. */
    val Keep: ImageVector
        @Composable @ReadOnlyComposable get() = keep.drawn

    private val keep = line("keep", "M7 4.5h10v15l-5-3.6-5 3.6z")

    /** The bookmark filled in: the page on the screen has one. */
    val Bookmarked: ImageVector by lazy { filled("bookmarked", "M7 4.5h10v15l-5-3.6-5 3.6z") }

    /** Back to where a jump started. */
    val BackTo: ImageVector
        @Composable @ReadOnlyComposable get() = backTo.drawn

    private val backTo = line("back-to", "M9 14l-5-5 5-5M4 9h10.5a5.5 5.5 0 0 1 0 11H11")

    /** Round to the start again, as for a book that's been read. */
    val StartAgain: ImageVector
        @Composable @ReadOnlyComposable get() = startAgain.drawn

    private val startAgain = line("start-again", "M4.5 12a7.5 7.5 0 1 0 2.2-5.3M6.7 2.9v3.8h3.8")

    /** A sun, as the bars draw it while the screen stays on. */
    val ScreenOn: ImageVector
        @Composable @ReadOnlyComposable get() = screenOn.drawn

    private val screenOn =
        line(
            "screen-on",
            "M16 12a4 4 0 1 1-8 0 4 4 0 0 1 8 0zM12 2.5v2M12 19.5v2M2.5 12h2M19.5 12h2" +
                "M5.3 5.3l1.4 1.4M17.3 17.3l1.4 1.4M5.3 18.7l1.4-1.4M17.3 6.7l1.4-1.4",
        )

    val More: ImageVector by lazy {
        filled(
            "more",
            "M12 4.3a1.4 1.4 0 1 1 0 2.8 1.4 1.4 0 0 1 0-2.8zM12 10.6a1.4 1.4 0 1 1 0 2.8 1.4 1.4 0 " +
                "0 1 0-2.8zM12 16.9a1.4 1.4 0 1 1 0 2.8 1.4 1.4 0 0 1 0-2.8z",
        )
    }

    val Lock: ImageVector
        @Composable @ReadOnlyComposable get() = lock.drawn

    private val lock = line("lock", "M6.5 10.5h11v9h-11zM8.5 10.5V8a3.5 3.5 0 0 1 7 0v2.5")

    /** An eye, to show a password as it's typed. */
    val Eye: ImageVector
        @Composable @ReadOnlyComposable get() = eye.drawn

    private val eye = line("eye", EYE)

    /** Hide the password: the eye, struck through. */
    val EyeOff: ImageVector
        @Composable @ReadOnlyComposable get() = eyeOff.drawn

    private val eyeOff = line("eye-off", "${EYE}M4 4l16 16")

    val Add: ImageVector
        @Composable @ReadOnlyComposable get() = add.drawn

    private val add = line("add", "M12 5v14M5 12h14")

    /** Clean up: a wand with a spark. */
    val CleanUp: ImageVector
        @Composable @ReadOnlyComposable get() = cleanUp.drawn

    private val cleanUp =
        line(
            "clean-up",
            "M4.5 19.5l10-10M16 3.5l.9 2.1 2.1.9-2.1.9-.9 2.1-.9-2.1-2.1-.9 2.1-.9z",
        )

    /** A chevron pointing left: back a page. */
    val ChevronBack: ImageVector
        @Composable @ReadOnlyComposable get() = chevronBack.drawn

    private val chevronBack = line("chevron-back", "M15 6l-6 6 6 6")

    /** The handle of a divider that's dragged sideways. */
    val Drag: ImageVector
        @Composable @ReadOnlyComposable get() = drag.drawn

    private val drag = line("drag", "M9 7l-5 5 5 5M15 7l5 5-5 5")

    /** Turning a page a quarter turn to the left. */
    val TurnLeft: ImageVector
        @Composable @ReadOnlyComposable get() = turnLeft.drawn

    private val turnLeft = line("turn-left", "M4.5 9.5h9a5.5 5.5 0 0 1 0 11H9M8 6L4.5 9.5 8 13")

    /** Turning a page a quarter turn to the right. */
    val TurnRight: ImageVector
        @Composable @ReadOnlyComposable get() = turnRight.drawn

    private val turnRight =
        line("turn-right", "M19.5 9.5h-9a5.5 5.5 0 0 0 0 11H15M16 6l3.5 3.5L16 13")

    /** An SMB server: a NAS's two drives. */
    val Nas: ImageVector
        @Composable @ReadOnlyComposable get() = nas.drawn

    private val nas = line("nas", NAS)

    /** A server out of reach: its drives, struck through. */
    val NasOff: ImageVector
        @Composable @ReadOnlyComposable get() = nasOff.drawn

    private val nasOff = line("nas-off", "${NAS}M3 3l18 18")

    /** An SFTP server: a terminal's prompt. */
    val Terminal: ImageVector
        @Composable @ReadOnlyComposable get() = terminal.drawn

    private val terminal = line("terminal", "M3.5 5h17v14h-17zM7.5 9.5l3 2.5-3 2.5M13 15h4")

    val Info: ImageVector
        @Composable @ReadOnlyComposable get() = info.drawn

    private val info =
        line("info", "M12 3.5a8.5 8.5 0 1 1 0 17 8.5 8.5 0 0 1 0-17zM12 11v5.5M12 7.8v.01")

    val Key: ImageVector
        @Composable @ReadOnlyComposable get() = key.drawn

    private val key =
        line("key", "M8.5 15.5a4 4 0 1 1 0-8 4 4 0 0 1 0 8zM12.5 11.5h8M17.5 11.5v3M20.5 11.5v2.5")

    val Contents: ImageVector
        @Composable @ReadOnlyComposable get() = contents.drawn

    private val contents =
        line("contents", "M9 6.5h11M9 12h11M9 17.5h11M4.5 6.5h.01M4.5 12h.01M4.5 17.5h.01")

    /** A magnifying glass. */
    val Search: ImageVector
        @Composable @ReadOnlyComposable get() = search.drawn

    private val search =
        line("search", "M16 16l4.5 4.5M17.5 11a6.5 6.5 0 1 1-13 0 6.5 6.5 0 0 1 13 0z")

    /** A page with lines on it, for a note. */
    val Note: ImageVector
        @Composable @ReadOnlyComposable get() = note.drawn

    private val note = line("note", "M5 4.5h10l4 4v11H5zM15 4.5v4h4M8.5 12.5h7M8.5 16h5")

    val Copy: ImageVector
        @Composable @ReadOnlyComposable get() = copy.drawn

    private val copy = line("copy", "M9 9h10.5v10.5H9zM15 9V4.5H4.5V15H9")

    /** Up out of a tray: sharing, and exporting. */
    val Share: ImageVector
        @Composable @ReadOnlyComposable get() = share.drawn

    private val share =
        line(
            "share",
            "M12 15V4M8 8l4-4 4 4M5 13v5.5A1.5 1.5 0 0 0 6.5 20h11a1.5 1.5 0 0 0 1.5-1.5V13",
        )

    /** Out of its box, into another app: Open with. */
    val OpenWith: ImageVector
        @Composable @ReadOnlyComposable get() = openWith.drawn

    private val openWith =
        line(
            "open-with",
            "M13.5 4.5h6v6M19.5 4.5L11 13M17.5 14v4a1.5 1.5 0 0 1-1.5 1.5H6A1.5 1.5 0 0 1 " +
                "4.5 18V8A1.5 1.5 0 0 1 6 6.5h4",
        )

    /** A page going out: highlights and notes written out to a file. */
    val Export: ImageVector
        @Composable @ReadOnlyComposable get() = export.drawn

    private val export =
        line("export", "M6 4.5h7.5l4.5 4.5v10.5H6zM13.5 4.5V9H18M12 17v-5M9.5 14.5L12 12l2.5 2.5")

    /** An eraser, for what reading has left of a book, rubbed out. */
    val Erase: ImageVector
        @Composable @ReadOnlyComposable get() = erase.drawn

    private val erase =
        line(
            "erase",
            "M9.5 19.5h10M5.4 14.1l8.7-8.7a1.8 1.8 0 0 1 2.5 0l2.5 2.5a1.8 1.8 0 0 1 0 2.5l-7.9 " +
                "7.9a2.5 2.5 0 0 1-1.8.7H8.8a1.8 1.8 0 0 1-1.3-.5l-2.1-2.1a1.8 1.8 0 0 1 0-2.3z" +
                "M9 10.5l5 5",
        )

    val Night: ImageVector
        @Composable @ReadOnlyComposable get() = night.drawn

    private val night = line("night", "M19 14.5A7.5 7.5 0 0 1 9.5 5a7.5 7.5 0 1 0 9.5 9.5z")

    val FitWidth: ImageVector
        @Composable @ReadOnlyComposable get() = fitWidth.drawn

    private val fitWidth = line("fit-width", "M4 12h16M7 9l-3 3 3 3M17 9l3 3-3 3")

    val TwoPages: ImageVector
        @Composable @ReadOnlyComposable get() = twoPages.drawn

    private val twoPages = line("two-pages", "M3.5 5.5h7.5v13H3.5zM13 5.5h7.5v13H13z")

    /** A wide page with a cut down its middle: its halves shown in turn. */
    val SplitPages: ImageVector
        @Composable @ReadOnlyComposable get() = splitPages.drawn

    private val splitPages = line("split-pages", "M3.5 6.5h17v11h-17zM12 3.5v17")

    /** Pages one under another, as they scroll: two pages side by side, stood on end. */
    val Scrolling: ImageVector
        @Composable @ReadOnlyComposable get() = scrolling.drawn

    private val scrolling = line("scrolling", "M5.5 3.5h13v7.5h-13zM5.5 13h13v7.5h-13z")

    val RightToLeft: ImageVector
        @Composable @ReadOnlyComposable get() = rightToLeft.drawn

    private val rightToLeft = line("right-to-left", "M20 12H4M10 6l-6 6 6 6")

    val SpacingTight: ImageVector
        @Composable @ReadOnlyComposable get() = spacingTight.drawn

    private val spacingTight = line("spacing-tight", "M5 8.5h14M5 12h14M5 15.5h14")

    val SpacingNormal: ImageVector
        @Composable @ReadOnlyComposable get() = spacingNormal.drawn

    private val spacingNormal = line("spacing-normal", "M5 7h14M5 12h14M5 17h14")

    /** The reader's bars, which a tap in the middle of the page shows: three lines. */
    val Bars: ImageVector
        @Composable @ReadOnlyComposable get() = spacingNormal.drawn

    val SpacingLoose: ImageVector
        @Composable @ReadOnlyComposable get() = spacingLoose.drawn

    private val spacingLoose = line("spacing-loose", "M5 5h14M5 12h14M5 19h14")

    val MarginsNarrow: ImageVector
        @Composable @ReadOnlyComposable get() = marginsNarrow.drawn

    private val marginsNarrow = line("margins-narrow", "M5 4.5h14v15H5zM7.5 9h9M7.5 12h9M7.5 15h9")

    val MarginsNormal: ImageVector
        @Composable @ReadOnlyComposable get() = marginsNormal.drawn

    private val marginsNormal = line("margins-normal", "M5 4.5h14v15H5zM9 9h6M9 12h6M9 15h6")

    val MarginsWide: ImageVector
        @Composable @ReadOnlyComposable get() = marginsWide.drawn

    private val marginsWide = line("margins-wide", "M5 4.5h14v15H5zM10.5 9h3M10.5 12h3M10.5 15h3")

    val Settings: ImageVector
        @Composable @ReadOnlyComposable get() = settings.drawn

    private val settings =
        line(
            "settings",
            "M4 7h10M18 7h2M4 17h4M12 17h8M16 5a2 2 0 1 1 0 4 2 2 0 0 1 0-4zM10 15a2 2 0 1 1 0 " +
                "4 2 2 0 0 1 0-4z",
        )
}

private const val DOWN = "M12 4v10M8 10l4 4 4-4M5 19.5h14"

private const val NAS = "M4.5 4.5h15v6h-15zM4.5 13.5h15v6h-15zM8 7.5h.01M8 16.5h.01"

private const val FOLDER =
    "M3.5 7.5a2 2 0 0 1 2-2h3.6l2.2 2.4h7.2a2 2 0 0 1 2 2v7.6a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2z"

private const val EYE =
    "M2.5 12s3.5-6.5 9.5-6.5 9.5 6.5 9.5 6.5-3.5 6.5-9.5 6.5S2.5 12 2.5 12zM12 9a3 3 0 1 1 0 6 3 3 0 0 " +
        "1 0-6z"

/**
 * A 24 dp icon drawn as a rounded line along [path], in SVG's syntax: 1.6 dp unless [width] says,
 * and at least 2 dp in e-ink, as on the E-ink boards, where a thinner line barely shows.
 */
private fun line(name: String, path: String, width: Float = 1.6f) = Line(name, path, width)

/** An icon drawn as a line, built the first time it's drawn in each of its two widths. */
private class Line(name: String, path: String, width: Float) {
    private val thin by lazy { drawnAlong(name, path, width) }
    private val eink by lazy { drawnAlong(name, path, max(width, EINK_WIDTH)) }

    /** The icon as it's drawn now: in e-ink or not. */
    val drawn: ImageVector
        @Composable @ReadOnlyComposable get() = if (Washi.eink) eink else thin
}

private const val EINK_WIDTH = 2f

private fun drawnAlong(name: String, path: String, width: Float): ImageVector =
    builder(name)
        .addPath(
            pathData = PathParser().parsePathString(path).toNodes(),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
        .build()

/** A 24 dp icon filled in along [path], for shapes too small to draw as lines, like dots. */
private fun filled(name: String, path: String): ImageVector =
    builder(name)
        .addPath(
            pathData = PathParser().parsePathString(path).toNodes(),
            fill = SolidColor(Color.Black),
        )
        .build()

private fun builder(name: String) =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    )
