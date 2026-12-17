package io.github.frankgrobbelaar.kendai.ui.kit

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** Kendai's icons: thin rounded lines, from the same paths as the design canvas's kit. */
object KendaiIcons {
    val Library: ImageVector by lazy {
        line(
            "library",
            "M3.5 5.5h6a2.5 2.5 0 0 1 2.5 2.5v11.5a2 2 0 0 0-2-2H3.5zM20.5 5.5h-6A2.5 2.5 0 0 0 " +
                "12 8v11.5a2 2 0 0 1 2-2h6.5z",
        )
    }

    val Jobs: ImageVector by lazy { line("jobs", DOWN) }

    /** Keep offline, drawn as the Jobs tab is: an arrow down onto the phone. */
    val KeepOffline: ImageVector by lazy { line("keep-offline", DOWN) }

    /** Download, as a language for reading text is: the same arrow down onto the phone. */
    val Download: ImageVector by lazy { line("download", DOWN) }

    val Folder: ImageVector by lazy { line("folder", FOLDER) }

    /** A folder with a plus: into a group, as well as any others. */
    val AddToGroup: ImageVector by lazy { line("add-to-group", "${FOLDER}M12 11v5M9.5 13.5h5") }

    /** A folder with an arrow into it: into a group, out of where it was. */
    val MoveToGroup: ImageVector by lazy {
        line("move-to-group", "${FOLDER}M9 13.5h6M13 11.5l2 2-2 2")
    }

    /** A pin: shown on Home. */
    val Pin: ImageVector by lazy { line("pin", "M9 4h6l-1 5 3 3H7l3-3zM12 12v8") }

    /** A pencil: rename. */
    val Rename: ImageVector by lazy { line("rename", "M5 19l1-4L15.5 5.5a2.1 2.1 0 0 1 3 3L9 18z") }

    /** A letter and a text cursor: rename a file. */
    val RenameFile: ImageVector by lazy {
        line("rename-file", "M4 18l4-11 4 11M5.5 14h5M15.5 6h4M17.5 6v12M15.5 18h4")
    }

    /** A page over another: move or copy a file. */
    val MoveOrCopy: ImageVector by lazy { line("move-or-copy", "M9 9h10v10H9zM5 15V5h10") }

    /** A bin: delete. */
    val Delete: ImageVector by lazy { line("delete", "M5 7h14M10 7V4.5h4V7M7 7l1 12.5h8L17 7") }

    val Chevron: ImageVector by lazy { line("chevron", "M9 6l6 6-6 6") }

    /** Sort and view: lines shorter and shorter. */
    val Sort: ImageVector by lazy { line("sort", "M4 7h16M4 12h11M4 17h6") }

    /** A chevron pointing down: a menu of choices opens under it. */
    val Dropdown: ImageVector by lazy { line("dropdown", "M6 9l6 6 6-6") }

    /** Up, as moving something up a list. */
    val Up: ImageVector by lazy { line("up", "M6 15l6-6 6 6") }

    val Back: ImageVector by lazy { line("back", "M19 12H5M11 6l-6 6 6 6") }

    /** A folder with a tick: only the folders you choose. */
    val FolderChosen: ImageVector by lazy {
        line("folder-chosen", "${FOLDER}M9 13.6l2.2 2.2 4.3-4.3")
    }

    /** A shield with a tick: nothing is sent anywhere. */
    val Private: ImageVector by lazy {
        line(
            "private",
            "M12 3.5l7 3v5.2c0 4.3-2.9 7.4-7 8.8-4.1-1.4-7-4.5-7-8.8V6.5zM9 12l2.2 2.2 4.3-4.2",
        )
    }

    val Check: ImageVector by lazy { line("check", "M5 12.5l4.5 4.5L19 7.5", width = 2.4f) }

    /** A job's tick once it's done, a little lighter than a chosen book's. */
    val Done: ImageVector by lazy { line("done", "M5 12.5l4.5 4.5L19 7.5", width = 2f) }

    /** Mark finished: the tick in the actions' own weight. */
    val MarkFinished: ImageVector by lazy { line("mark-finished", "M5 12.5l4.5 4.5L19 7.5") }

    /** A tick in a circle: synced. */
    val Synced: ImageVector by lazy {
        line("synced", "M12 3.5a8.5 8.5 0 1 1 0 17 8.5 8.5 0 0 1 0-17zM8.5 12.5l2.5 2.5 4.5-5")
    }

    /** A star: a favourite. */
    val Favourite: ImageVector by lazy {
        line("favourite", "M12 4l2.4 5 5.4.7-4 3.7 1 5.4-4.8-2.6-4.8 2.6 1-5.4-4-3.7 5.4-.7z")
    }

    /** An eye struck through: hide. */
    val Hide: ImageVector by lazy {
        line(
            "hide",
            "M3.5 12c2-3.5 5-5.5 8.5-5.5s6.5 2 8.5 5.5c-2 3.5-5 5.5-8.5 5.5S5.5 15.5 3.5 12" +
                "zM12 9.5a2.5 2.5 0 1 1 0 5 2.5 2.5 0 0 1 0-5zM4.5 4.5l15 15",
        )
    }

    val Close: ImageVector by lazy { line("close", "M6 6l12 12M18 6L6 18") }

    val Pause: ImageVector by lazy { line("pause", "M8.5 5.5v13M15.5 5.5v13", width = 1.8f) }

    val Resume: ImageVector by lazy { filled("resume", "M8 5.5v13l10-6.5z") }

    /** Read-aloud's previous sentence: back to a bar. */
    val Previous: ImageVector by lazy { line("previous", "M6.5 6v12M18 6.5v11L9.5 12z") }

    /** Read-aloud's next sentence: on to a bar. */
    val Next: ImageVector by lazy { line("next", "M17.5 6v12M6 6.5v11l8.5-5.5z") }

    /** The sleep timer's clock. */
    val Timer: ImageVector by lazy {
        line("timer", "M12 8v4l2.5 2.5M12 4a8 8 0 1 1 0 16 8 8 0 0 1 0-16z")
    }

    /** Hearing a voice first: a speaker and its sound. */
    val Listen: ImageVector by lazy {
        line(
            "listen",
            "M4.5 9.5h3L12 5.5v13l-4.5-4h-3zM15.5 9a4 4 0 0 1 0 6M18 6.5a7.5 7.5 0 0 1 0 11",
        )
    }

    /** A job card's Cancel, drawn as its Pause is. */
    val Cancel: ImageVector by lazy { line("cancel", "M6 6l12 12M18 6L6 18", width = 1.8f) }

    /** Two turning arrows: a book made into another format. */
    val Convert: ImageVector by lazy {
        line(
            "convert",
            "M5 9.5A7 7 0 0 1 17.5 6.5M19 4v4.5h-4.5M19 14.5A7 7 0 0 1 6.5 17.5M5 20v-4.5h4.5",
        )
    }

    /** A bookmark, for what a book keeps: its place. */
    val Keep: ImageVector by lazy { line("keep", "M7 4.5h10v15l-5-3.6-5 3.6z") }

    /** The bookmark filled in: the page on the screen has one. */
    val Bookmarked: ImageVector by lazy { filled("bookmarked", "M7 4.5h10v15l-5-3.6-5 3.6z") }

    /** Back to where a jump started. */
    val BackTo: ImageVector by lazy {
        line("back-to", "M9 14l-5-5 5-5M4 9h10.5a5.5 5.5 0 0 1 0 11H11")
    }

    /** Round to the start again, as for a book that's been read. */
    val StartAgain: ImageVector by lazy {
        line("start-again", "M4.5 12a7.5 7.5 0 1 0 2.2-5.3M6.7 2.9v3.8h3.8")
    }

    /** A sun, as the bars draw it while the screen stays on. */
    val ScreenOn: ImageVector by lazy {
        line(
            "screen-on",
            "M16 12a4 4 0 1 1-8 0 4 4 0 0 1 8 0zM12 2.5v2M12 19.5v2M2.5 12h2M19.5 12h2" +
                "M5.3 5.3l1.4 1.4M17.3 17.3l1.4 1.4M5.3 18.7l1.4-1.4M17.3 6.7l1.4-1.4",
        )
    }

    val More: ImageVector by lazy {
        filled(
            "more",
            "M12 4.3a1.4 1.4 0 1 1 0 2.8 1.4 1.4 0 0 1 0-2.8zM12 10.6a1.4 1.4 0 1 1 0 2.8 1.4 1.4 0 " +
                "0 1 0-2.8zM12 16.9a1.4 1.4 0 1 1 0 2.8 1.4 1.4 0 0 1 0-2.8z",
        )
    }

    val Lock: ImageVector by lazy {
        line("lock", "M6.5 10.5h11v9h-11zM8.5 10.5V8a3.5 3.5 0 0 1 7 0v2.5")
    }

    /** An eye, to show a password as it's typed. */
    val Eye: ImageVector by lazy { line("eye", EYE) }

    /** Hide the password: the eye, struck through. */
    val EyeOff: ImageVector by lazy { line("eye-off", "${EYE}M4 4l16 16") }

    val Add: ImageVector by lazy { line("add", "M12 5v14M5 12h14") }

    /** Clean up: a wand with a spark. */
    val CleanUp: ImageVector by lazy {
        line(
            "clean-up",
            "M4.5 19.5l10-10M16 3.5l.9 2.1 2.1.9-2.1.9-.9 2.1-.9-2.1-2.1-.9 2.1-.9z",
        )
    }

    /** A chevron pointing left: back a page. */
    val ChevronBack: ImageVector by lazy { line("chevron-back", "M15 6l-6 6 6 6") }

    /** The handle of a divider that's dragged sideways. */
    val Drag: ImageVector by lazy { line("drag", "M9 7l-5 5 5 5M15 7l5 5-5 5") }

    /** Turning a page a quarter turn to the left. */
    val TurnLeft: ImageVector by lazy {
        line("turn-left", "M4.5 9.5h9a5.5 5.5 0 0 1 0 11H9M8 6L4.5 9.5 8 13")
    }

    /** Turning a page a quarter turn to the right. */
    val TurnRight: ImageVector by lazy {
        line("turn-right", "M19.5 9.5h-9a5.5 5.5 0 0 0 0 11H15M16 6l3.5 3.5L16 13")
    }

    /** An SMB server: a NAS's two drives. */
    val Nas: ImageVector by lazy { line("nas", NAS) }

    /** A server out of reach: its drives, struck through. */
    val NasOff: ImageVector by lazy { line("nas-off", "${NAS}M3 3l18 18") }

    /** An SFTP server: a terminal's prompt. */
    val Terminal: ImageVector by lazy {
        line("terminal", "M3.5 5h17v14h-17zM7.5 9.5l3 2.5-3 2.5M13 15h4")
    }

    val Info: ImageVector by lazy {
        line("info", "M12 3.5a8.5 8.5 0 1 1 0 17 8.5 8.5 0 0 1 0-17zM12 11v5.5M12 7.8v.01")
    }

    val Key: ImageVector by lazy {
        line("key", "M8.5 15.5a4 4 0 1 1 0-8 4 4 0 0 1 0 8zM12.5 11.5h8M17.5 11.5v3M20.5 11.5v2.5")
    }

    val Contents: ImageVector by lazy {
        line("contents", "M9 6.5h11M9 12h11M9 17.5h11M4.5 6.5h.01M4.5 12h.01M4.5 17.5h.01")
    }

    /** A magnifying glass. */
    val Search: ImageVector by lazy {
        line("search", "M16 16l4.5 4.5M17.5 11a6.5 6.5 0 1 1-13 0 6.5 6.5 0 0 1 13 0z")
    }

    /** A page with lines on it, for a note. */
    val Note: ImageVector by lazy {
        line("note", "M5 4.5h10l4 4v11H5zM15 4.5v4h4M8.5 12.5h7M8.5 16h5")
    }

    val Copy: ImageVector by lazy { line("copy", "M9 9h10.5v10.5H9zM15 9V4.5H4.5V15H9") }

    /** Up out of a tray: sharing, and exporting. */
    val Share: ImageVector by lazy {
        line(
            "share",
            "M12 15V4M8 8l4-4 4 4M5 13v5.5A1.5 1.5 0 0 0 6.5 20h11a1.5 1.5 0 0 0 1.5-1.5V13",
        )
    }

    /** Out of its box, into another app: Open with. */
    val OpenWith: ImageVector by lazy {
        line(
            "open-with",
            "M13.5 4.5h6v6M19.5 4.5L11 13M17.5 14v4a1.5 1.5 0 0 1-1.5 1.5H6A1.5 1.5 0 0 1 " +
                "4.5 18V8A1.5 1.5 0 0 1 6 6.5h4",
        )
    }

    /** A page going out: highlights and notes written out to a file. */
    val Export: ImageVector by lazy {
        line("export", "M6 4.5h7.5l4.5 4.5v10.5H6zM13.5 4.5V9H18M12 17v-5M9.5 14.5L12 12l2.5 2.5")
    }

    /** An eraser, for what reading has left of a book, rubbed out. */
    val Erase: ImageVector by lazy {
        line(
            "erase",
            "M9.5 19.5h10M5.4 14.1l8.7-8.7a1.8 1.8 0 0 1 2.5 0l2.5 2.5a1.8 1.8 0 0 1 0 2.5l-7.9 " +
                "7.9a2.5 2.5 0 0 1-1.8.7H8.8a1.8 1.8 0 0 1-1.3-.5l-2.1-2.1a1.8 1.8 0 0 1 0-2.3z" +
                "M9 10.5l5 5",
        )
    }

    val Night: ImageVector by lazy {
        line("night", "M19 14.5A7.5 7.5 0 0 1 9.5 5a7.5 7.5 0 1 0 9.5 9.5z")
    }

    val FitWidth: ImageVector by lazy { line("fit-width", "M4 12h16M7 9l-3 3 3 3M17 9l3 3-3 3") }

    val TwoPages: ImageVector by lazy {
        line("two-pages", "M3.5 5.5h7.5v13H3.5zM13 5.5h7.5v13H13z")
    }

    val RightToLeft: ImageVector by lazy { line("right-to-left", "M20 12H4M10 6l-6 6 6 6") }

    val SpacingTight: ImageVector by lazy { line("spacing-tight", "M5 8.5h14M5 12h14M5 15.5h14") }

    val SpacingNormal: ImageVector by lazy { line("spacing-normal", "M5 7h14M5 12h14M5 17h14") }

    val SpacingLoose: ImageVector by lazy { line("spacing-loose", "M5 5h14M5 12h14M5 19h14") }

    val MarginsNarrow: ImageVector by lazy {
        line("margins-narrow", "M5 4.5h14v15H5zM7.5 9h9M7.5 12h9M7.5 15h9")
    }

    val MarginsNormal: ImageVector by lazy {
        line("margins-normal", "M5 4.5h14v15H5zM9 9h6M9 12h6M9 15h6")
    }

    val MarginsWide: ImageVector by lazy {
        line("margins-wide", "M5 4.5h14v15H5zM10.5 9h3M10.5 12h3M10.5 15h3")
    }

    val Settings: ImageVector by lazy {
        line(
            "settings",
            "M4 7h10M18 7h2M4 17h4M12 17h8M16 5a2 2 0 1 1 0 4 2 2 0 0 1 0-4zM10 15a2 2 0 1 1 0 " +
                "4 2 2 0 0 1 0-4z",
        )
    }
}

private const val DOWN = "M12 4v10M8 10l4 4 4-4M5 19.5h14"

private const val NAS = "M4.5 4.5h15v6h-15zM4.5 13.5h15v6h-15zM8 7.5h.01M8 16.5h.01"

private const val FOLDER =
    "M3.5 7.5a2 2 0 0 1 2-2h3.6l2.2 2.4h7.2a2 2 0 0 1 2 2v7.6a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2z"

private const val EYE =
    "M2.5 12s3.5-6.5 9.5-6.5 9.5 6.5 9.5 6.5-3.5 6.5-9.5 6.5S2.5 12 2.5 12zM12 9a3 3 0 1 1 0 6 3 3 0 0 " +
        "1 0-6z"

/**
 * A 24 dp icon drawn as a rounded line, 1.6 dp unless [width] says, along [path] in SVG's syntax.
 */
private fun line(name: String, path: String, width: Float = 1.6f): ImageVector =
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
