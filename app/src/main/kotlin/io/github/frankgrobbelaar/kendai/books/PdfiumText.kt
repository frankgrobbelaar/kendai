package io.github.frankgrobbelaar.kendai.books

import io.legere.pdfiumandroid.PdfTextPage

/**
 * A page's text as PDFium reads it, and which of PDFium's characters each of its own is: PDFium
 * counts a letter outside Unicode's first plane as one character, and Kotlin as two.
 */
internal class PdfiumText(val text: String, private val indices: IntArray?) {
    /** Which of PDFium's characters is at [offset] in [text]. */
    fun indexAt(offset: Int): Int = indices?.get(offset) ?: offset

    companion object {
        /**
         * [text]'s [count] characters, read at once, or a letter at a time if what's read at once
         * doesn't add up to them.
         */
        fun of(text: PdfTextPage, count: Int): PdfiumText {
            val whole = text.textPageGetText(0, count)
            return when {
                whole == null -> aLetterAtATime(text, count)
                whole.length == count -> PdfiumText(whole, null)
                whole.codePointCount(0, whole.length) == count ->
                    PdfiumText(whole, indicesOf(whole))
                else -> aLetterAtATime(text, count)
            }
        }

        /**
         * [text] read a letter at a time, each as PDFium spells it: a letter it can't spell shows
         * as nothing, and one outside Unicode's first plane, which Kotlin spells with two of its
         * characters, as one that's missing. PdfiumAndroidKt cuts that letter's number down to
         * Kotlin's size, so it isn't read as a number.
         */
        private fun aLetterAtATime(text: PdfTextPage, count: Int): PdfiumText =
            PdfiumText(
                String(
                    CharArray(count) {
                        val letter = text.textPageGetText(it, 1).orEmpty()
                        if (letter.isEmpty()) NOTHING else letter.singleOrNull() ?: MISSING
                    }
                ),
                null,
            )

        private fun indicesOf(text: String): IntArray {
            val indices = IntArray(text.length)
            var index = 0
            for (offset in text.indices) {
                indices[offset] = index
                // The first half of a pair is the same character as the second.
                if (!text[offset].isHighSurrogate()) index++
            }
            return indices
        }

        private const val MISSING = '�'

        /** A character that stands for nothing, which tidying the lines leaves out. */
        private const val NOTHING = '\u0000'
    }
}
