package io.github.frankgrobbelaar.kendai.books

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class LinkColoursTest {
    private fun coloured(html: String): String =
        String(withLinkColours(html.toByteArray()), Charsets.UTF_8)

    @Test
    fun `a chapter's body says what colour its links are`() {
        assertEquals(
            "<html><head></head><body style=\"$COLOURS\"><p>Call me Ishmael.</p></body></html>",
            coloured("<html><head></head><body><p>Call me Ishmael.</p></body></html>"),
        )
    }

    @Test
    fun `a body with a style of its own keeps it, after the link colours`() {
        assertEquals(
            """<body class="text" style="${COLOURS}margin: 0">""",
            coloured("""<body class="text" style="margin: 0">"""),
        )
        assertEquals("<BODY STYLE='${COLOURS}margin: 0'>", coloured("<BODY STYLE='margin: 0'>"))
    }

    @Test
    fun `quotes in the body's other attributes don't count as its style`() {
        assertEquals(
            """<body style="$COLOURS" title="a > b" class="x style='y'">""",
            coloured("""<body title="a > b" class="x style='y'">"""),
        )
    }

    @Test
    fun `the rest of the chapter stays as it was, whatever its letters`() {
        val html = "<head><title>Café</title></head><body>\n<p>吾輩は猫である。</p></body>"

        assertEquals(html.replace("<body>", "<body style=\"$COLOURS\">"), coloured(html))
    }

    @Test
    fun `a chapter with no body, or a style it can't add to, is left alone`() {
        val noBody = "<html><head></head><bodyx/></html>".toByteArray()
        assertSame(noBody, withLinkColours(noBody))
        val bareStyle = "<body style=margin:0>".toByteArray()
        assertSame(bareStyle, withLinkColours(bareStyle))
    }

    private companion object {
        const val COLOURS =
            "--USER__linkColor: var(--RS__linkColor); --USER__visitedColor: var(--RS__visitedColor); "
    }
}
