package io.github.frankgrobbelaar.kendai.cleanup

import android.graphics.Bitmap
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.filter.FilterFactory
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceGray
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import io.github.frankgrobbelaar.kendai.books.OutlineEntry
import io.github.frankgrobbelaar.kendai.cleanup.PagePicture.Kind
import io.github.frankgrobbelaar.kendai.convert.ConvertException
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File

/**
 * A cleaned-up PDF, written with PDFBox, its pages drawn again: each a picture as big as the page
 * was on paper, a JPEG for a page in colour, a JPEG of one grey component for a page in grey, and a
 * page of bits compressed as faxes are, CCITT Group 4, for one in black and white, with the text
 * read on it, if it was, laid over it. JPEGs are at quality 85, or 75 if they're [shrunk]. Images
 * go to a scratch file in [scratch] as they're added.
 */
internal class PdfPagesWriter(scratch: File, shrunk: Boolean = false) : Closeable {
    private val document = PDDocument(MemoryUsageSetting.setupTempFileOnly().setTempDir(scratch))
    private val pages = mutableListOf<PDPage>()
    private val quality = if (shrunk) SHRUNK_QUALITY else JPEG_QUALITY
    private val layers = TextLayers(document)

    /** [page]'s picture as the PDF keeps it. */
    fun encode(page: Cleaned): PagePicture {
        val picture = page.picture
        val (kind, bytes) =
            when {
                page is Cleaned.Bilevel -> Kind.Fax to fax(picture.planes[0])
                picture.grey -> Kind.Grey to Jpeg.grey(picture.planes[0], quality)
                else -> Kind.Colour to jpegOf(picture, quality)
            }
        return PagePicture(kind, picture.width, picture.height, bytes)
    }

    /** Adds a page of [picture], drawn at [dpi], as the next page, with the [text] read on it. */
    fun add(picture: PagePicture, dpi: Float, text: PageText? = null) {
        val image =
            when (picture.kind) {
                Kind.Fax -> faxOf(picture)
                Kind.Grey -> greyOf(picture)
                Kind.Colour -> JPEGFactory.createFromByteArray(document, picture.bytes)
            }
        val width = picture.width * POINTS / dpi
        val height = picture.height * POINTS / dpi
        val pdfPage = PDPage(PDRectangle(width, height))
        document.addPage(pdfPage)
        pages += pdfPage
        PDPageContentStream(document, pdfPage).use { it.drawImage(image, 0f, 0f, width, height) }
        if (text != null) layers.lay(pdfPage, text, UserBox(0f, 0f, width, height), rotation = 0)
    }

    /** The book's [outline], each line going to the page [pageOf] says its page became. */
    fun outline(outline: List<OutlineEntry>, pageOf: (Int) -> Int?) {
        if (outline.isEmpty() || pages.isEmpty()) return
        val root = PDDocumentOutline()
        val parents = mutableListOf<PDOutlineNode>(root)
        for (entry in outline) {
            val page = pageOf(entry.page)?.let(pages::getOrNull) ?: continue
            val item =
                PDOutlineItem().apply {
                    title = entry.title
                    setDestination(page)
                }
            val depth = entry.depth.coerceIn(0, parents.size - 1)
            parents[depth].addLast(item)
            while (parents.size > depth + 1) parents.removeAt(parents.size - 1)
            parents += item
        }
        document.documentCatalog.documentOutline = root
    }

    /** Gives the PDF its [title] and [author], as its original had them or as they're changed. */
    fun details(title: String?, author: String?) {
        val information = document.documentInformation
        if (title != null) information.title = title
        if (author != null) information.author = author
        information.producer = PRODUCER
    }

    fun save(to: File) = document.save(to)

    override fun close() = document.close()

    /** A JPEG of one grey component, which PDFBox's own JPEGs can't be. */
    private fun greyOf(picture: PagePicture): PDImageXObject =
        PDImageXObject(
            document,
            ByteArrayInputStream(picture.bytes),
            COSName.DCT_DECODE,
            picture.width,
            picture.height,
            Byte.SIZE_BITS,
            PDDeviceGray.INSTANCE,
        )

    /** A black and white picture of one bit a pixel compressed as faxes are. */
    private fun faxOf(picture: PagePicture): PDImageXObject =
        PDImageXObject(
                document,
                ByteArrayInputStream(picture.bytes),
                COSName.CCITTFAX_DECODE,
                picture.width,
                picture.height,
                1,
                PDDeviceGray.INSTANCE,
            )
            .apply {
                cosObject.setItem(
                    COSName.DECODE_PARMS,
                    faxParameters(picture.width, picture.height),
                )
            }

    private companion object {
        const val POINTS = 72f
        const val JPEG_QUALITY = 85

        const val PRODUCER = "kendai"
    }
}

/**
 * A page's picture as a PDF keeps it: its [bytes], compressed as its [kind] says, [width] by
 * [height] pixels.
 */
internal class PagePicture(val kind: Kind, val width: Int, val height: Int, val bytes: ByteArray) {
    /** How a page's picture is compressed: as faxes are, or as a JPEG, grey or in colour. */
    enum class Kind {
        Fax,
        Grey,
        Colour,
    }
}

/** [picture] as a JPEG at [quality], in colour, as Android writes them. */
internal fun jpegOf(picture: Picture, quality: Int): ByteArray {
    val bitmap = picture.toBitmap()
    try {
        return ByteArrayOutputStream()
            .also { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }
            .toByteArray()
    } finally {
        bitmap.recycle()
    }
}

/** [plane], black and white, as a picture of one bit a pixel compressed as faxes are ([fax]). */
internal fun fax(plane: Plane): ByteArray {
    val rowBytes = (plane.width + Byte.SIZE_BITS - 1) / Byte.SIZE_BITS
    val bits = ByteArray(rowBytes * plane.height)
    for (y in 0 until plane.height) {
        for (x in 0 until plane.width) {
            // The encoder takes 1 for black.
            if (plane[x, y] < LEVELS / 2) {
                val at = y * rowBytes + x / Byte.SIZE_BITS
                bits[at] = (bits[at].toInt() or (HIGH_BIT ushr (x % Byte.SIZE_BITS))).toByte()
            }
        }
    }
    return fax(bits, plane.width, plane.height)
}

/**
 * A black and white picture [width] by [height] pixels, its [bits] a row at a time, each row in
 * whole bytes, the first pixel in a byte's high bit and 1 for black, compressed as faxes are, CCITT
 * Group 4, by PDFBox's own encoder, given the bits rather than the bitmap its CCITTFactory takes,
 * which it reads wrongly on Android.
 */
internal fun fax(bits: ByteArray, width: Int, height: Int): ByteArray {
    val length = (width + Byte.SIZE_BITS - 1) / Byte.SIZE_BITS * height
    val fax = ByteArrayOutputStream()
    FilterFactory.INSTANCE.getFilter(COSName.CCITTFAX_DECODE)
        .encode(ByteArrayInputStream(bits, 0, length), fax, faxParameters(width, height), 0)
    return fax.toByteArray()
}

/** What a PDF's fax [width] by [height] pixels says of itself: Group 4, as K < 0 says. */
internal fun faxParameters(width: Int, height: Int) =
    COSDictionary().apply {
        setInt(COSName.K, -1)
        setInt(COSName.COLUMNS, width)
        setInt(COSName.ROWS, height)
    }

private const val HIGH_BIT = 0x80

/**
 * The quality Shrink saves JPEGs at: the IJG encoder's own default, in the middle of the 50 to 95
 * its guide suggests for photographs.
 */
internal const val SHRUNK_QUALITY = 75

/**
 * A page of a PDF kept as it is: the original's [page], with more quarter [turns] clockwise, and
 * the part of it to [show], in shares of the page as it's shown once it's turned.
 */
internal data class KeptPage(val page: Int, val turns: Int = 0, val show: Share = Share.Whole)

/**
 * A PDF's own pages put in a new order, turned, cropped, split and left out, without drawing them
 * again, so their text, links and outline stay, moved with them ([PageReferences]): what Clean up
 * does when no fix changes a page's pixels. A page shown twice, as a two-page scan's halves are, is
 * a second page sharing the first's content, each cropped to its half.
 */
internal object PdfRearranger {
    /**
     * Writes [source] to [to] with [pages] in it, with scratch files in [scratch], each with the
     * [text] read on it laid over it, if there is any, and its oversized pictures shrunk if it's to
     * [shrink], each decoded with no more than [mostPixels], and the [details] changed written into
     * it, telling [progress] how far that's got. [text] reads each page, given its index among
     * [pages], as it's shown, before it's cropped to the part it shows.
     */
    suspend fun rearrange(
        source: File,
        pages: List<KeptPage>,
        to: File,
        scratch: File,
        shrink: Boolean = false,
        mostPixels: Int = MOST_PIXELS,
        text: suspend (Int, KeptPage) -> PageText? = { _, _ -> null },
        details: NewDetails? = null,
        progress: (Float) -> Unit = {},
    ) {
        val memory = MemoryUsageSetting.setupTempFileOnly().setTempDir(scratch)
        val document =
            try {
                PDDocument.load(source, memory)
            } catch (e: InvalidPasswordException) {
                throw ConvertException(ConvertFailure.Password, e)
            }
        document.use {
            // A PDF that's only protected from changes is the user's to change.
            it.isAllSecurityToBeRemoved = true
            val originals = it.pages.toList().onEach(::settle)
            // As they were, before the first of a page's halves changes the page itself.
            val boxes = originals.map { page -> boxOf(page.cropBox) }
            val rotations = originals.map { page -> page.rotation }
            val copies = originals.map { page -> COSDictionary(page.cosObject) }
            val used = HashSet<Int>()
            val kept = pages.map { page ->
                val copy =
                    if (used.add(page.page)) originals[page.page]
                    else PDPage(COSDictionary(copies[page.page]))
                val rotation = Math.floorMod(rotations[page.page] + QUARTER * page.turns, FULL_TURN)
                copy.rotation = rotation
                copy.cropBox = rectangleOf(shownToPdf(page.show, boxes[page.page], rotation))
                copy
            }
            PageReferences(it, originals, kept, pages).move()
            val tree = it.documentCatalog.cosObject.getCOSDictionary(COSName.PAGES)
            tree.setItem(COSName.KIDS, COSArray())
            tree.setInt(COSName.COUNT, 0)
            kept.forEach(it::addPage)
            val layers = TextLayers(it)
            kept.forEachIndexed { index, copy ->
                val page = pages[index]
                val read = text(index, page) ?: return@forEachIndexed
                layers.lay(copy, read, boxes[page.page], copy.rotation, page.show)
            }
            if (shrink) PdfPictures.shrink(kept, mostPixels, progress)
            details?.let { changed -> PdfDetailsWriter.write(it, changed) }
            it.save(to)
        }
    }

    /** Gives [page] what it inherits from the page tree above it, so it keeps it as it moves. */
    private fun settle(page: PDPage) {
        page.mediaBox = page.mediaBox
        page.cropBox = page.cropBox
        page.rotation = page.rotation
        page.resources?.let { page.resources = it }
    }

    private fun boxOf(rectangle: PDRectangle) =
        UserBox(
            rectangle.lowerLeftX,
            rectangle.lowerLeftY,
            rectangle.upperRightX,
            rectangle.upperRightY,
        )

    private fun rectangleOf(box: UserBox) =
        PDRectangle(box.left, box.bottom, box.right - box.left, box.top - box.bottom)

    private const val QUARTER = 90
    private const val FULL_TURN = 360
}

/**
 * A box in a PDF page's own space, whose y goes up: from [left] and [bottom] to [right] and [top].
 */
internal data class UserBox(val left: Float, val bottom: Float, val right: Float, val top: Float)

/**
 * [shown], in shares of a page as it's shown, turned [rotation] degrees clockwise, as a box in the
 * page's own space, on the page's [box].
 */
internal fun shownToPdf(shown: Share, box: UserBox, rotation: Int): UserBox {
    // Shares of the page as it is unturned, from its top left corner.
    val (across, down) =
        when (Math.floorMod(rotation, FULL)) {
            QUARTER_TURN -> (shown.top to shown.bottom) to (1 - shown.right to 1 - shown.left)
            HALF_TURN -> (1 - shown.right to 1 - shown.left) to (1 - shown.bottom to 1 - shown.top)
            THREE_QUARTERS -> (1 - shown.bottom to 1 - shown.top) to (shown.left to shown.right)
            else -> (shown.left to shown.right) to (shown.top to shown.bottom)
        }
    val width = box.right - box.left
    val height = box.top - box.bottom
    return UserBox(
        left = box.left + across.first * width,
        bottom = box.top - down.second * height,
        right = box.left + across.second * width,
        top = box.top - down.first * height,
    )
}

private const val FULL = 360
private const val QUARTER_TURN = 90
private const val HALF_TURN = 180
private const val THREE_QUARTERS = 270
