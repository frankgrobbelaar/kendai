package io.github.frankgrobbelaar.kendai.books

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.readium.r2.shared.util.resource.InMemoryResource
import org.robolectric.RobolectricTestRunner

// Readium's URLs are Android's.
@RunWith(RobolectricTestRunner::class)
class ServedChaptersTest {
    private fun headed(html: String): String = String(withHead(html.toByteArray()), Charsets.UTF_8)

    @Test
    fun `a chapter with no head gets an empty one, just after its html tag`() {
        assertEquals(
            "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head></head><body><p>Words</p></body></html>",
            headed("<html xmlns=\"http://www.w3.org/1999/xhtml\"><body><p>Words</p></body></html>"),
        )
        // However its html tag is written, and whatever comes before it.
        val declared =
            listOf(
                    """<?xml version="1.0"?>""",
                    "<!DOCTYPE html>",
                    """<HTML title="a > b">""",
                    "<BODY>",
                )
                .joinToString("\n")
        assertEquals(declared.replace("""b">""", """b"><head></head>"""), headed(declared))
    }

    @Test
    fun `a header isn't a head`() {
        assertEquals(
            "<html><head></head><body><header>Loomings</header></body></html>",
            headed("<html><body><header>Loomings</header></body></html>"),
        )
    }

    @Test
    fun `a head Readium can't find the end of gets one it can, before it`() {
        // Readium looks for exactly `</head>`, which a head closed in its own tag, or with a space
        // before its >, or not at all, as HTML lets it be, doesn't have.
        val chapters =
            listOf(
                "<html><head/><body><p>Words</p></body></html>",
                "<html><head><title>Loomings</title><body><p>Words</p></body></html>",
                "<html><head><title>Loomings</title></head ><body><p>Words</p></body></html>",
            )

        for (html in chapters) {
            assertEquals(html.replace("<html>", "<html><head></head>"), headed(html))
        }
    }

    @Test
    fun `a chapter with no html tag either is left as it was, as a head can't help it`() {
        val bytes = "<body><p>Words</p></body>".toByteArray()

        assertSame(bytes, withHead(bytes))
    }

    @Test
    fun `the rest of a chapter that gets a head stays as it was, whatever its letters`() {
        val html = """<html lang="ja"><body><p>吾輩は猫である。Café</p></body></html>"""
        val latin = "<html><body><p>Café</p></body></html>".toByteArray(Charsets.ISO_8859_1)

        assertArrayEquals(
            html.replace("<html lang=\"ja\">", "<html lang=\"ja\"><head></head>").toByteArray(),
            withHead(html.toByteArray()),
        )
        assertArrayEquals(
            "<html><head></head><body><p>Café</p></body></html>".toByteArray(Charsets.ISO_8859_1),
            withHead(latin),
        )
    }

    @Test
    fun `a chapter that has a head is left as it was, byte for byte`() {
        val chapters =
            listOf(
                "<html><head><title>Loomings</title></head><body><header>1</header></body></html>",
                "<HTML><HEAD PROFILE=\"x\"></HEAD><BODY></BODY></HTML>",
            )

        for (html in chapters) {
            val bytes = html.toByteArray()
            assertSame(html, bytes, withHead(bytes))
        }
    }

    @Test
    fun `a file is served as a chapter if its book says it's HTML, or else if its name does`() =
        runTest {
            val html = "<html><body><p>Words</p></body></html>"
            suspend fun served(name: String, mediaType: MediaType?): String {
                val file = InMemoryResource(html.toByteArray())
                val served = asServed(checkNotNull(Url(name)), mediaType, file)
                return String(checkNotNull(served.read().getOrNull()))
            }
            val headed = "<html><head></head><body"

            assertEquals(headed, served("OEBPS/page.xml", MediaType.XHTML).substringBefore(' '))
            assertEquals(headed, served("OEBPS/page.htm", null).substringBefore(' '))
            assertEquals(html, served("OEBPS/page.html", MediaType.TEXT))
        }
}
