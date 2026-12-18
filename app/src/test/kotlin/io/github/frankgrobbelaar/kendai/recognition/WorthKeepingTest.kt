package io.github.frankgrobbelaar.kendai.recognition

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorthKeepingTest {
    @Test
    fun `a word with a letter or a digit is kept however unsure Tesseract is, but a short one`() {
        assertTrue(worthKeeping("Kokoro", confidence = 12f))
        assertTrue(worthKeeping("1984", confidence = 5f))
        assertTrue(worthKeeping("(see", confidence = 20f))
    }

    @Test
    fun `a Chinese, Japanese or Korean word is kept however unsure Tesseract is, being short`() {
        assertTrue(worthKeeping("日本語", confidence = 3f))
        // With digits among its characters too.
        assertTrue(worthKeeping("3日", confidence = 15f))
        assertTrue(worthKeeping("第1章", confidence = 10f))
        // Korean is written with spaces, but most of its words are a syllable or a few.
        assertTrue(worthKeeping("한국", confidence = 10f))
    }

    @Test
    fun `a short word Tesseract is barely sure of isn't kept, as one read off a photo isn't`() {
        assertFalse(worthKeeping("Ee", confidence = 15f))
        assertFalse(worthKeeping("iil", confidence = 19f))
        assertTrue(worthKeeping("iil", confidence = 20f))
        assertTrue(worthKeeping("of", confidence = 60f))
    }

    @Test
    fun `a mark is kept only if Tesseract is fairly sure of it`() {
        assertFalse(worthKeeping("|", confidence = 30f))
        assertFalse(worthKeeping("~—", confidence = 49f))
        assertTrue(worthKeeping("—", confidence = 80f))
    }

    @Test
    fun `nothing at all isn't a word`() {
        assertFalse(worthKeeping(" ", confidence = 99f))
        assertFalse(worthKeeping("", confidence = 99f))
    }
}
