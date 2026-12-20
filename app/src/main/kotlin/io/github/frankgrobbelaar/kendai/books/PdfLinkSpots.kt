package io.github.frankgrobbelaar.kendai.books

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.io.RandomAccessBufferedFileInputStream
import com.tom_roush.pdfbox.io.ScratchFile
import com.tom_roush.pdfbox.pdfparser.PDFParser
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionGoTo
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitHeightDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitRectangleDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitWidthDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageXYZDestination
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * A spot on a page, as shares of it as it's drawn: how far [across] it is from its left, and [down]
 * from its top, each null if what says where it is doesn't say.
 */
internal data class PageSpot(val across: Float?, val down: Float?)

/**
 * Where the links in the PDF in [file] go on the pages they go to: PDFium says only which page, so
 * PDFBox reads the place on it from the file. PDFBox reads every object the PDF's catalog leads to
 * as it opens it, which takes a while for a big PDF, so it's opened in the background as soon as a
 * page with links to other pages is shown ([openAhead]), and kept open for the next, as following
 * one link is often followed by another, until no such page has been shown nor link asked for in
 * [idle] milliseconds, or kendai goes into the background ([letGo]), as PDFBox holds much of a big
 * PDF in memory. A PDF over [mostAhead] bytes isn't opened ahead, as PDFBox reads all of it, and
 * copies its streams, each time it opens it: it's opened as a link's first asked for, and kept open
 * for the next the same way. The streams PDFBox reads are kept in a file in [scratch], a folder of
 * kendai's own. A PDF locked with a [password] stays open until it's [close]d instead, as the
 * password is let go once it's open, so it can't be opened again.
 */
internal class PdfLinkSpots(
    private val file: File,
    password: String?,
    private val scratch: File,
    private val idle: Long = IDLE_MILLIS,
    context: CoroutineContext = Dispatchers.IO,
    mostAhead: Long = MOST_AHEAD_BYTES,
) : Closeable {
    private var password = password
    private val locked = password != null
    private var document: PDDocument? = null
    private var unreadable = false
    private var closed = false

    /** Whether it's small enough to open ahead. */
    private val opensAhead = file.length() <= mostAhead

    // Where the PDF is opened ahead, and let go once it's idle.
    private val scope = CoroutineScope(SupervisorJob() + context)
    private var idling: Job? = null

    /** The PDF opening ahead, while it is: a page with links shown meanwhile leaves it to. */
    @Volatile private var ahead: Job? = null

    /** Whether PDFBox has the PDF open: from a link asked for until it's let go. */
    internal val isOpen: Boolean
        @Synchronized get() = document != null

    /**
     * Where on page [to] the link [index] on page [from] goes, as the page is drawn; the links
     * counted from 0 as PDFium lists a page's, in the order the page has them. Null for a link that
     * says only the page, or once PDFBox can't read the PDF, whatever stopped it.
     */
    @Synchronized
    fun spotOf(from: Int, index: Int, to: Int): PageSpot? = reading { document ->
        val link = linksOn(document.getPage(from)).getOrNull(index)
        val place = link?.let { placeOf(PDAnnotationLink(it), document) }
        place?.let { spotOn(document.getPage(to), it) }
    }

    /**
     * Opens the PDF in the background, if it isn't open and isn't too big to, as a page with links
     * to other pages is shown, so the first followed needn't wait while PDFBox reads it; and keeps
     * it open for [idle] milliseconds more. While it's opening, nothing more is done.
     */
    fun openAhead() {
        if (!opensAhead || ahead?.isActive == true) return
        ahead = scope.launch { synchronized(this@PdfLinkSpots) { reading {} } }
    }

    /**
     * Lets the PDF go, as kendai goes into the background, where Android may want the memory PDFBox
     * holds; it's opened again as it's next wanted. One locked with a password stays open, as it
     * couldn't be.
     */
    fun letGo() {
        if (!locked) scope.launch { synchronized(this@PdfLinkSpots) { release() } }
    }

    /**
     * What [read] makes of the PDF, opened if it isn't; null once it's closed, or once PDFBox can't
     * read it, whatever stopped it. It's let go once [idle] passes without another, unless it's
     * locked.
     */
    private fun <T> reading(read: (PDDocument) -> T?): T? {
        val made: T? =
            try {
                opened()?.let(read)
            } catch (_: IOException) {
                null
            } catch (_: RuntimeException) {
                // PDFBox throws these too at what it can't make sense of, as a page that isn't
                // there.
                null
            } catch (_: StackOverflowError) {
                // PDFBox follows a PDF's tree of pages as deep as it goes, which a damaged one can
                // make endless.
                givenUp()
            } catch (_: OutOfMemoryError) {
                // Or holds more of a PDF than there's room for, which is let go with it.
                givenUp()
            }
        if (!locked) letGoLater()
        return made
    }

    @Synchronized
    override fun close() {
        closed = true
        password = null
        scope.cancel()
        release()
    }

    /** The PDF as PDFBox reads it, opened if it isn't; null if it can't be, or it's closed. */
    private fun opened(): PDDocument? = if (closed || unreadable) null else document ?: load()

    /**
     * Opens the PDF, which is unreadable if that fails, so it isn't tried again. Whatever stops
     * PDFBox as it opens it, the PDF's file is let go, and the file it keeps the streams it reads
     * in: PDFBox lets them go itself only for an [IOException].
     */
    private fun load(): PDDocument {
        unreadable = true
        scratch.mkdirs()
        // The streams PDFBox reads are kept in a file rather than in memory, as a big PDF's are
        // big, in kendai's own folder, so one left by kendai stopped as it read is deleted.
        val memory = MemoryUsageSetting.setupTempFileOnly().setTempDir(scratch)
        val loaded =
            RandomAccessBufferedFileInputStream(file).closedUnlessKept { source ->
                ScratchFile(memory).closedUnlessKept { streams ->
                    PDFParser(source, password.orEmpty(), streams).run {
                        parse()
                        pdDocument
                    }
                }
            }
        document = loaded
        unreadable = false
        password = null
        return loaded
    }

    /** Lets the PDF go once [idle] has passed without another link asked for. */
    private fun letGoLater() {
        idling?.cancel()
        idling = scope.launch {
            delay(idle)
            synchronized(this@PdfLinkSpots) { if (isActive) release() }
        }
    }

    /** Lets the PDF go for good, as PDFBox can't read it: nothing read. */
    private fun <T> givenUp(): T? {
        unreadable = true
        release()
        return null
    }

    /** Closes the PDF, if it's open. */
    private fun release() {
        val open = document ?: return
        document = null
        try {
            open.close()
        } catch (_: IOException) {
            // It only lets go of the file, and is let go of all the same: there's nothing to do.
        }
    }
}

/**
 * What [open] makes with this, which is closed if it makes nothing, whatever stops it, and else
 * kept open, as what it made goes on reading it.
 */
private inline fun <C : Closeable, T> C.closedUnlessKept(open: (C) -> T): T {
    var kept = false
    try {
        return open(this).also { kept = true }
    } finally {
        if (!kept) {
            try {
                close()
            } catch (_: IOException) {
                // What stopped it says more, and it's let go all the same.
            }
        }
    }
}

/** [page]'s links, as PDFium lists them: each of its annotations that's a link, in order. */
private fun linksOn(page: PDPage): List<COSDictionary> {
    val annotations = page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray
    return (0 until (annotations?.size() ?: 0))
        .mapNotNull { annotations?.getObject(it) as? COSDictionary }
        .filter { it.getNameAsString(COSName.SUBTYPE) == LINK }
}

/** Where [link] goes, written on it or in [document]'s names for places, if it says. */
private fun placeOf(link: PDAnnotationLink, document: PDDocument): PDPageDestination? =
    when (val place = link.destination ?: (link.action as? PDActionGoTo)?.destination) {
        is PDPageDestination -> place
        is PDNamedDestination ->
            namedPlace(document.documentCatalog.cosObject, place.namedDestination)
        else -> null
    }

/**
 * The place called [name] in [catalog]'s names for places: in its tree of them, as PDFs have kept
 * them since PDF 1.2, or else in its older dictionary of them. A place is written as itself, or as
 * a dictionary's D.
 */
private fun namedPlace(catalog: COSDictionary, name: String): PDPageDestination? {
    val names = catalog.getDictionaryObject(COSName.NAMES) as? COSDictionary
    val tree = names?.getDictionaryObject(COSName.DESTS) as? COSDictionary
    val older = catalog.getDictionaryObject(COSName.DESTS) as? COSDictionary
    val place = tree?.let { valueIn(it, name) } ?: older?.getDictionaryObject(name)
    val written = (place as? COSDictionary)?.getDictionaryObject(COSName.D) ?: place
    return written?.let { PDDestination.create(it) as? PDPageDestination }
}

/**
 * The value called [name] in the tree of names under [node]. It's walked here rather than by
 * PDFBox, which follows a tree that loops back on itself until the stack runs out: a node already
 * [seen] isn't walked again, and none [DEEPEST] or more below the top.
 */
private fun valueIn(
    node: COSDictionary,
    name: String,
    seen: MutableSet<COSDictionary> = Collections.newSetFromMap(IdentityHashMap()),
    depth: Int = 0,
): COSBase? {
    if (depth >= DEEPEST || !seen.add(node)) return null
    val names = node.getDictionaryObject(COSName.NAMES) as? COSArray
    val kids = node.getDictionaryObject(COSName.KIDS) as? COSArray
    return when {
        // Its names and their values, in turn.
        names != null ->
            (0 until names.size() - 1 step 2)
                .firstOrNull { (names.getObject(it) as? COSString)?.string == name }
                ?.let { names.getObject(it + 1) }
        kids != null ->
            (0 until kids.size())
                .asSequence()
                .mapNotNull { kids.getObject(it) as? COSDictionary }
                .filter { mayHold(it, name) }
                .firstNotNullOfOrNull { valueIn(it, name, seen, depth + 1) }
        else -> null
    }
}

/**
 * Whether [node], in a tree of names, may hold [name]: it's between the first and last of the names
 * the node says it holds, if it says so the right way round.
 */
private fun mayHold(node: COSDictionary, name: String): Boolean {
    val limits = (node.getDictionaryObject(COSName.LIMITS) as? COSArray)?.takeIf { it.size() == 2 }
    val first = (limits?.getObject(0) as? COSString)?.string
    val last = (limits?.getObject(1) as? COSString)?.string
    return first == null || last == null || first > last || name in first..last
}

/**
 * Where on [page], as it's drawn, turned as it says, [place] is: how far across, from its left, and
 * down, from its top, as shares of it, each as far as the place says. Null if it says neither.
 */
private fun spotOn(page: PDPage, place: PDPageDestination): PageSpot? {
    val (left, top) =
        when (place) {
            is PDPageXYZDestination -> place.left to place.top
            is PDPageFitWidthDestination -> UNSAID to place.top
            is PDPageFitRectangleDestination -> place.left to place.top
            is PDPageFitHeightDestination -> place.left to UNSAID
            else -> return null
        }
    val box = page.cropBox
    // A page turned a quarter has its bottom left drawn at the top left, so how far up a place is
    // goes across, and how far across goes down; and so on round.
    val (across, down) =
        when (page.rotation.mod(FULL_TURN)) {
            QUARTER_TURN ->
                top.said { (it - box.lowerLeftY) / box.height } to
                    left.said { (it - box.lowerLeftX) / box.width }
            HALF_TURN ->
                left.said { (box.upperRightX - it) / box.width } to
                    top.said { (it - box.lowerLeftY) / box.height }
            THREE_QUARTER_TURN ->
                top.said { (box.upperRightY - it) / box.height } to
                    left.said { (box.upperRightX - it) / box.width }
            else ->
                left.said { (it - box.lowerLeftX) / box.width } to
                    top.said { (box.upperRightY - it) / box.height }
        }
    return PageSpot(across?.share(), down?.share()).takeIf { it.across != null || it.down != null }
}

/** This share of a page, within it, if it's a number. */
private fun Float.share(): Float? = takeIf { it.isFinite() }?.coerceIn(0f, 1f)

/** [share] of this, if a place says it: PDFBox gives a side a place leaves unsaid as -1. */
private inline fun Int.said(share: (Float) -> Float): Float? = takeIf {
    it != UNSAID
}
    ?.let { share(it.toFloat()) }

/** What PDFBox gives for a side a place leaves unsaid. */
private const val UNSAID = -1

/**
 * How long the PDF is kept open after a page with links is shown or a link's asked for, for the
 * next: minutes, as a page with links can take as long to read.
 */
private const val IDLE_MILLIS = 5 * 60_000L

/**
 * The biggest PDF opened ahead, as a page with links shows: PDFBox reads all of a PDF it opens, and
 * copies its streams, so a bigger one is opened only as a link's followed.
 */
private const val MOST_AHEAD_BYTES = 32L * 1024 * 1024

/** How far down a tree of names is walked: deeper than a PDF's go, and short of the stack's end. */
private const val DEEPEST = 32

private const val LINK = "Link"
private const val FULL_TURN = 360
private const val QUARTER_TURN = 90
private const val HALF_TURN = 180
private const val THREE_QUARTER_TURN = 270
