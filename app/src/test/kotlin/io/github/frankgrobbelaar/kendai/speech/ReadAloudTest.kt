package io.github.frankgrobbelaar.kendai.speech

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test
import org.readium.r2.shared.util.Language

class ReadAloudTest {
    private val phone = Locale.forLanguageTag("en-ZA")

    @Test
    fun `a book is read aloud in its own language`() {
        assertEquals("fr", readingLanguage(Language("fr"), phone).language)
    }

    @Test
    fun `a book that doesn't say its language is read in the phone's`() {
        assertEquals(phone, readingLanguage(Language("und"), phone))
        assertEquals(phone, readingLanguage(null, phone))
    }
}
