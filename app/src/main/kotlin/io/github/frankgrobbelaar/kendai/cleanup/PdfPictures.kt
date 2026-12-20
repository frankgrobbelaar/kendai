package io.github.frankgrobbelaar.kendai.cleanup

import android.graphics.Bitmap
import com.tom_roush.pdfbox.contentstream.PDFStreamEngine
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.contentstream.operator.OperatorProcessor
import com.tom_roush.pdfbox.contentstream.operator.state.Concatenate
import com.tom_roush.pdfbox.contentstream.operator.state.Restore
import com.tom_roush.pdfbox.contentstream.operator.state.Save
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.IOException
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * A PDF's oversized pictures shrunk in place, for a PDF whose pages aren't drawn again, so its
 * text, links and outline stay. Only a picture with more pixels than [SHRUNK_DPI] gives it where
 * it's drawn largest is scaled down and saved again: as a fax if it was black and white, or as a
 * JPEG, grey if it is, at no more than its own quality. One that wouldn't come out smaller keeps
 * its bytes, as does one kendai can't read, or whose look saving it again could change: a mask, a
 * picture with a see-through part, colours other than grey or red, green and blue, or JPEG 2000 or
 * JBIG2.
 */
internal object PdfPictures {
    /**
     * Shrinks the oversized pictures [pages] draw, each decoded with no more than [mostPixels],
     * telling [progress] how far it's got and stopping, if asked, after any picture.
     */
    suspend fun shrink(pages: List<PDPage>, mostPixels: Int, progress: (Float) -> Unit = {}) {
        val sizes = DrawnSizes()
        for (page in pages) {
            currentCoroutineContext().ensureActive()
            // A page whose drawing can't be read could draw any picture bigger: none is shrunk.
            if (!sizes.measured(page)) return
        }
        val oversized = sizes.scales.filterValues { it < 1f }.toList()
        oversized.forEachIndexed { i, (stream, scale) ->
            shrink(PDImageXObject(PDStream(stream), null), scale, mostPixels)
            progress((i + 1f) / oversized.size)
            currentCoroutineContext().ensureActive()
        }
    }

    // Whatever PDFBox or Android trips over in decoding a picture, it's one picture of many: it's
    // left as it is, and the rest are shrunk.
    @Suppress("TooGenericExceptionCaught")
    private fun shrink(image: PDImageXObject, scale: Float, mostPixels: Int) {
        val stream = image.cosObject
        val isJpeg = PDStream(stream).filters == listOf(COSName.DCT_DECODE)
        if (!shrinkable(image, isJpeg)) return
        val fit =
            minOf(scale.toDouble(), sqrt(mostPixels / (image.width.toDouble() * image.height)))
        val width = (image.width * fit).roundToInt().coerceAtLeast(1)
        val height = (image.height * fit).roundToInt().coerceAtLeast(1)
        // A JPEG is decoded by Android, at half its size or less where that still gives enough, and
        // its quality kept.
        val jpeg = if (isJpeg) stream.createRawInputStream().use { it.readBytes() } else null
        val picture =
            try {
                when {
                    jpeg != null ->
                        decodedAtMost(jpeg, width * height, shorter = null)?.let(::pictureOf)
                    isBlackAndWhite(image) && fitsWhole(image, mostPixels) ->
                        blackAndWhite(image, width, height)
                    else ->
                        image.getImage(null, subsampling(image, width, height))?.let {
                            pictureOf(scaledDown(it, width, height))
                        }
                }
            } catch (_: Exception) {
                // A picture that can't be decoded is left as it is.
                null
            } ?: return
        val saved = savedAgain(image, picture, jpeg?.let(Jpeg::qualityOf))
        if (saved.bytes.size < stream.length) saved.into(stream, picture.width, picture.height)
    }

    /**
     * [picture], [image]'s scaled down, as it's saved again: a fax if it was black and white, or a
     * JPEG at 75 or its [own] quality if that's lower, grey if it was grey or every pixel is. An
     * ICC profile is kept, and with it the picture's components, so its colours stay as they were.
     */
    private fun savedAgain(image: PDImageXObject, picture: Picture, own: Int?): Saved {
        val space = image.cosObject.getDictionaryObject(COSName.COLORSPACE)
        val profile = ((space as? COSArray)?.getObject(1) as? COSStream)?.getInt(COSName.N)
        val quality = minOf(SHRUNK_QUALITY, own ?: SHRUNK_QUALITY)
        val grey = if (profile != null) profile == 1 else picture.grey
        return when {
            isBlackAndWhite(image) ->
                Saved(fax(picture.luminance()), COSName.CCITTFAX_DECODE, 1, COSName.DEVICEGRAY)
            grey ->
                Saved(
                    Jpeg.grey(picture.luminance(), quality),
                    COSName.DCT_DECODE,
                    Byte.SIZE_BITS,
                    COSName.DEVICEGRAY.takeIf { profile == null },
                )
            else ->
                Saved(
                    jpegOf(picture, quality),
                    COSName.DCT_DECODE,
                    Byte.SIZE_BITS,
                    COSName.DEVICERGB.takeIf { profile == null },
                )
        }
    }

    /**
     * Whether [image] can be shrunk without changing how it looks: it's not a mask or masked, it's
     * in grey or red, green and blue, as a JPEG's ICC profile can say too, and it's decoded by
     * PDFBox or, if it's a JPEG, by Android.
     */
    private fun shrinkable(image: PDImageXObject, isJpeg: Boolean): Boolean {
        val stream = image.cosObject
        val plain = UNSHRINKABLE.none { stream.getDictionaryObject(it) != null }
        val readable = PDStream(stream).filters.all { it in READABLE }
        val colours =
            when (val space = stream.getDictionaryObject(COSName.COLORSPACE)) {
                COSName.DEVICEGRAY,
                COSName.DEVICERGB -> true
                is COSArray ->
                    isJpeg &&
                        space.getObject(0) == COSName.ICCBASED &&
                        (space.getObject(1) as? COSStream)?.getInt(COSName.N) in ICC_COMPONENTS
                else -> false
            }
        return plain &&
            readable &&
            colours &&
            !image.isStencil &&
            image.bitsPerComponent in 1..Byte.SIZE_BITS
    }

    /**
     * [bitmap] as a picture, let go of: a few coloured pixels, a signature's, keep it in colour.
     */
    private fun pictureOf(bitmap: Bitmap): Picture =
        try {
            bitmap.toPicture(faintColour = true)
        } finally {
            bitmap.recycle()
        }

    /** Whether [image] is black and white: a bit a pixel, in grey. */
    private fun isBlackAndWhite(image: PDImageXObject): Boolean =
        image.bitsPerComponent == 1 &&
            image.cosObject.getDictionaryObject(COSName.COLORSPACE) == COSName.DEVICEGRAY

    /**
     * Whether black and white [image]'s bits, read whole, take no more memory than a picture of
     * [mostPixels] decoded whole does, four bytes a pixel.
     */
    private fun fitsWhole(image: PDImageXObject, mostPixels: Int): Boolean =
        image.width.toLong() * image.height <= mostPixels.toLong() * Int.SIZE_BYTES * Byte.SIZE_BITS

    /**
     * Black and white [image], read whole, scaled down to [width] by [height]: each pixel black if
     * any of those it stands for is, so a line a pixel wide in a fax scanned finer is kept, which
     * taking one pixel in every few, as PDFBox does, could lose. Its bits are read as its filters
     * leave them, with 0 for black, as grey has it; a picture whose Decode array turns them about
     * isn't shrunk.
     */
    private fun blackAndWhite(image: PDImageXObject, width: Int, height: Int): Picture {
        val bits = image.createInputStream().use { it.readBytes() }
        val rowBytes = (image.width + Byte.SIZE_BITS - 1) / Byte.SIZE_BITS
        // The column of the scaled down picture each of the picture's columns falls in.
        val across = IntArray(image.width) { (it.toLong() * width / image.width).toInt() }
        val plane = Plane(width, height).apply { levels.fill(WHITE.toByte()) }
        for (row in 0 until image.height) {
            val y = (row.toLong() * height / image.height).toInt()
            for (x in 0 until image.width) {
                val byte = bits[row * rowBytes + x / Byte.SIZE_BITS].toInt()
                if (byte and (HIGH_BIT ushr (x % Byte.SIZE_BITS)) == 0) plane[across[x], y] = 0
            }
        }
        return Picture(listOf(plane))
    }

    /** How many of [image]'s pixels PDFBox reads one of, across and down, to give enough. */
    private fun subsampling(image: PDImageXObject, width: Int, height: Int): Int =
        minOf(image.width / width, image.height / height).coerceAtLeast(1)

    /**
     * A picture saved again: its [bytes], [filter], [bits] a component and [colours], or null to
     * keep its own.
     */
    private class Saved(
        val bytes: ByteArray,
        val filter: COSName,
        val bits: Int,
        val colours: COSName?,
    ) {
        /** Puts this in place of what [stream] had, [width] by [height] pixels. */
        fun into(stream: COSStream, width: Int, height: Int) {
            stream.createRawOutputStream().use { it.write(bytes) }
            stream.setItem(COSName.FILTER, filter)
            val parameters =
                if (filter == COSName.CCITTFAX_DECODE) faxParameters(width, height) else null
            stream.setItem(COSName.DECODE_PARMS, parameters)
            stream.setInt(COSName.WIDTH, width)
            stream.setInt(COSName.HEIGHT, height)
            stream.setInt(COSName.BITS_PER_COMPONENT, bits)
            if (colours != null) stream.setItem(COSName.COLORSPACE, colours)
            stream.removeItem(COSName.DL)
        }
    }

    /**
     * How far each picture the pages draw could be scaled and still have [SHRUNK_DPI] where it's
     * drawn largest, as the pages' drawing places it: below 1 where it's oversized. Only what
     * places pictures is followed, so their text, whose fonts kendai leaves out, isn't read.
     */
    private class DrawnSizes : PDFStreamEngine() {
        val scales = HashMap<COSStream, Float>()

        init {
            addOperator(Concatenate())
            addOperator(Save())
            addOperator(Restore())
            addOperator(DrawPicture())
        }

        /** Follows [page]'s drawing: whether it could be read. */
        // Whatever PDFBox trips over in a page's drawing, the book is kept as it was, unshrunk.
        @Suppress("TooGenericExceptionCaught")
        fun measured(page: PDPage): Boolean =
            try {
                processPage(page)
                true
            } catch (_: Exception) {
                false
            }

        private inner class DrawPicture : OperatorProcessor() {
            override fun getName() = "Do"

            override fun process(operator: Operator, operands: List<COSBase>) {
                val name = operands.firstOrNull() as? COSName ?: return
                try {
                    when (val drawn = resources?.getXObject(name)) {
                        is PDFormXObject -> shown(drawn)
                        is PDImageXObject -> placed(drawn)
                    }
                } catch (_: IOException) {
                    // A picture or form that can't be read is left as it is.
                }
            }
        }

        /** Follows [form]'s drawing, unless it's drawn within as many forms as PDFBox draws. */
        private fun shown(form: PDFormXObject) {
            if (level >= MOST_FORMS) return
            increaseLevel()
            try {
                showForm(form)
            } finally {
                decreaseLevel()
            }
        }

        private fun placed(image: PDImageXObject) {
            if (image.width <= 0 || image.height <= 0) return
            // The picture fills a square a point a side, which the matrix stretches to its size.
            val matrix = graphicsState.currentTransformationMatrix
            val width = hypot(matrix.scaleX, matrix.shearY) / POINTS
            val height = hypot(matrix.shearX, matrix.scaleY) / POINTS
            val scale = maxOf(width * SHRUNK_DPI / image.width, height * SHRUNK_DPI / image.height)
            scales.merge(image.cosObject, scale) { old, new -> maxOf(old, new) }
        }
    }

    private const val POINTS = 72f

    /**
     * How many forms deep a picture is followed, as PDFBox's own drawing follows them: a form that
     * draws itself goes no further.
     */
    private const val MOST_FORMS = 50

    /** How many components an ICC profile has for grey, or red, green and blue. */
    private val ICC_COMPONENTS = setOf(1, 3)

    /** What makes a picture's look depend on more than its own pixels. */
    private val UNSHRINKABLE = listOf(COSName.SMASK, COSName.MASK, COSName.DECODE, COSName.F)

    /** The first pixel's bit in a byte of a picture of a bit a pixel. */
    private const val HIGH_BIT = 0x80

    private val READABLE =
        setOf(
            COSName.FLATE_DECODE,
            COSName.LZW_DECODE,
            COSName.RUN_LENGTH_DECODE,
            COSName.ASCII_HEX_DECODE,
            COSName.ASCII85_DECODE,
            COSName.CCITTFAX_DECODE,
            COSName.DCT_DECODE,
        )
}
