package io.github.frankgrobbelaar.kendai.cleanup

import java.io.Closeable
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * A word read in a picture of a page: its [text], and the [box] round it, in the picture's pixels.
 */
@Serializable data class Word(val text: String, val box: PixelBox)

/** A line of [words] read in a picture of a page, which has at least one. */
@Serializable
data class TextLine(val words: List<Word>) {
    /** The box round its words, in the picture's pixels. */
    @Transient val box: PixelBox = words.map { it.box }.reduce(PixelBox::union)
}

/**
 * Reads the text in pictures of pages, one page at a time, holding what it needs for that until
 * it's closed: Tesseract, in kendai (recognition/TesseractRecogniser.kt).
 */
interface TextRecogniser : Closeable {
    /**
     * The lines of text in [page], a grey picture drawn at [dpi], in the order they're read,
     * telling [progress] how far it's got, from 0 to 1. Stops when it's cancelled, partway through
     * the page if it can.
     */
    suspend fun read(page: Plane, dpi: Float, progress: (Float) -> Unit = {}): List<TextLine>
}

/**
 * The lines [engine] reads on [page], drawn at [dpi], telling [progress] how far it's got: a page
 * under 200 dpi is read scaled up to 300, as Tesseract reads small letters better so, but to no
 * more than [mostPixels], as many as a page is drawn with, so a big page, drawn under 200 dpi to
 * fit them, isn't drawn again bigger, and one that can be scaled up only a little is read as it is;
 * the words' boxes are then scaled back to the page's pixels.
 */
internal suspend fun readText(
    engine: TextRecogniser,
    page: Plane,
    dpi: Float,
    mostPixels: Int,
    progress: (Float) -> Unit,
): List<TextLine> {
    val fits = sqrt(mostPixels / (page.width.toDouble() * page.height)).toFloat()
    val readDpi = minOf(READ_DPI, dpi * fits)
    val factor = readDpi / dpi
    if (dpi >= LEAST_READ_DPI || factor < LEAST_SCALE) return engine.read(page, dpi, progress)
    val lines = engine.read(page.scaled(factor), readDpi, progress)
    return lines.map { line ->
        TextLine(line.words.map { it.copy(box = it.box.scaledBack(factor, page.whole)) })
    }
}

/** This box, in a picture scaled by [factor], in the picture before, within its [whole]. */
private fun PixelBox.scaledBack(factor: Float, whole: PixelBox) =
    PixelBox(
        floor(left / factor).toInt().coerceIn(0, whole.right),
        floor(top / factor).toInt().coerceIn(0, whole.bottom),
        ceil(right / factor).toInt().coerceIn(0, whole.right),
        ceil(bottom / factor).toInt().coerceIn(0, whole.bottom),
    )

/** The resolution a page under [LEAST_READ_DPI] is scaled up to, to read its text. */
private const val READ_DPI = 300f

/** The least resolution a page's text is read at as it is. */
private const val LEAST_READ_DPI = 200f

/** The least a page is scaled up by to read its text: any less isn't worth a copy of it. */
private const val LEAST_SCALE = 1.1f
