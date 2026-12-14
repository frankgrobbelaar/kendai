package io.github.frankgrobbelaar.kendai.recognition

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorthKeepingTest {
    @Test
    fun `a word with a letter or a digit is kept however unsure Tesseract is`() {
        assertTrue(worthKeeping("Kokoro", confidence = 12f))
        assertTrue(worthKeeping("1984", confidence = 5f))
        assertTrue(worthKeeping("日本語", confidence = 3f))
        assertTrue(worthKeeping("(see", confidence = 20f))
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
