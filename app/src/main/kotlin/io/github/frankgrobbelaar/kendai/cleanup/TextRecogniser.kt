package io.github.frankgrobbelaar.kendai.cleanup

import java.io.Closeable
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
