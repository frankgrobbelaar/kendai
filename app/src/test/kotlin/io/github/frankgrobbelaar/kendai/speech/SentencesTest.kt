package io.github.frankgrobbelaar.kendai.speech

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.robolectric.RobolectricTestRunner

/** The sentences read aloud. */
@OptIn(ExperimentalReadiumApi::class)
@RunWith(RobolectricTestRunner::class)
class SentencesTest {
    private fun split(text: String) =
        sentencesIn(language = null).tokenize(text).map(text::substring).map(String::trim)

    @Test
    fun `a title's full stop doesn't end a sentence`() {
        assertEquals(
            listOf("\"Mr. Holmes is in,\" said Dr. Watson.", "He sat down."),
            split("\"Mr. Holmes is in,\" said Dr. Watson. He sat down."),
        )
    }

    @Test
    fun `other sentences end where they did`() {
        assertEquals(
            listOf("It was late.", "Who came?", "Mrs. Hudson did."),
            split("It was late. Who came? Mrs. Hudson did."),
        )
    }
}
