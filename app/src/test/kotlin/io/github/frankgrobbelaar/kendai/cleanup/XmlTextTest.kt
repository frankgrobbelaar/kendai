package io.github.frankgrobbelaar.kendai.cleanup

import io.github.frankgrobbelaar.kendai.library.declaredUtf8
import io.github.frankgrobbelaar.kendai.library.xmlTextOf
import java.io.IOException
import java.io.StringReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class XmlTextTest {
    @Test
    fun `XML is written back as it was, character for character`() {
        val xml =
            '﻿' +
                listOf(
                        """<?xml version='1.0' encoding="UTF-8"?>""",
                        """<!DOCTYPE book [ <!ENTITY nbsp "&#160;"> <!-- > --> ]>""",
                        """<book xmlns:dc='urn:dc' a = "1 &amp; 2" b='>'>""",
                        """  <!-- a <comment> -->""",
                        """  <?pi with > inside?>""",
                        """  <dc:title>Tom &amp; Jerry&nbsp;&#x263A;</dc:title>""",
                        """  <p>3 < 4 and a stray &</p>""",
                        """  <![CDATA[ <not a tag> ]]>""",
                        """  <empty   />""",
                        """  <unclosed><br>text""",
                        """</book>""",
                    )
                    .joinToString("\n", postfix = "\n")

        assertEquals(xml, XmlDocument.parse(xml).toString())
    }

    @Test
    fun `long text comes in pieces that join up as it was`() {
        val text = "x".repeat(200_000)

        val tokens = XmlTokens(StringReader("<a>$text</a>")).all()

        assertEquals(text, tokens.filterIsInstance<XmlToken.Raw>().joinToString("") { it.text })
    }

    @Test
    fun `an element's text and attributes are read with their entities`() {
        val book = XmlDocument.parse("<b t='Tom &amp; Jerry'>A &lt; <![CDATA[B &]]> &#65;</b>").root

        assertEquals("A < B & A", book?.text)
        assertEquals("Tom & Jerry", book?.attribute("t"))
    }

    @Test
    fun `an attribute changes in its own quotes and the rest of the tag stays`() {
        val element = XmlDocument.parse("<meta  name='cover'\n  content='x' />").root!!

        element.setAttribute("content", "it's <new>")
        element.setAttribute("id", """a"b""")
        element.removeAttribute("name")

        assertEquals(
            "<meta\n" + """  content='it&apos;s &lt;new&gt;' id="a&quot;b" />""",
            element.startTag,
        )
    }

    @Test
    fun `new elements are set in as their neighbours are, and removing closes the gap`() {
        val document =
            XmlDocument.parse(listOf("<m>", "  <a/>", "  <b/>", "</m>").joinToString("\n"))
        val m = document.root!!
        val a = m.child("a")!!

        m.insertAfter(XmlElement.of("x", text = "1 < 2"), a)
        m.append(XmlElement.of("y", "k" to "v"))
        m.remove(a)

        assertEquals(
            listOf("<m>", "  <x>1 &lt; 2</x>", "  <b/>", """  <y k="v"/>""", "</m>")
                .joinToString("\n"),
            document.toString(),
        )
    }

    @Test
    fun `an empty element holds what's put in it`() {
        val document = XmlDocument.parse("<r><e /></r>")

        document.root?.child("e")?.setText("t")

        assertEquals("<r><e>t</e></r>", document.toString())
    }

    @Test
    fun `characters XML can't hold are left out of what's written`() {
        assertEquals("ab", escapeXml("a\u0001b"))
    }

    @Test
    fun `XML is read in the encoding it says it's in, and said to be in UTF-8 after`() {
        val xml = """<?xml version="1.0" encoding="windows-1251"?><t>Привет</t>"""

        val text = xmlTextOf(xml.toByteArray(charset("windows-1251")))

        assertEquals(xml, text)
        assertEquals("""<?xml version="1.0" encoding="UTF-8"?><t>Привет</t>""", declaredUtf8(text))
    }

    @Test
    fun `a declaration after white space says the encoding, and is written in UTF-8`() {
        val xml = "\n  " + """<?xml version="1.0" encoding="windows-1251"?><t>Привет</t>"""

        val text = xmlTextOf(xml.toByteArray(charset("windows-1251")))

        assertEquals(xml, text)
        assertEquals(xml.replace("windows-1251", "UTF-8"), declaredUtf8(text))
    }

    @Test
    fun `XML with a byte order mark is read in its encoding`() {
        val mark = byteArrayOf(0xFE.toByte(), 0xFF.toByte())

        assertEquals("<t>é</t>", xmlTextOf(mark + "<t>é</t>".toByteArray(Charsets.UTF_16BE)))
    }

    @Test
    fun `bytes that aren't text in the XML's encoding fail rather than change`() {
        val broken = "<t>".toByteArray() + byteArrayOf(0xC3.toByte())

        assertThrows(IOException::class.java) { xmlTextOf(broken) }
    }

    @Test
    fun `a namespace's prefix is the one declared nearest`() {
        val outer = XmlDocument.parse("<a xmlns:x='urn:x'><b xmlns:y='urn:x'/></a>").root!!
        val inner = outer.child("b")!!

        assertEquals("y:", prefixFor("urn:x", listOf(outer, inner)))
        assertEquals("x:", prefixFor("urn:x", listOf(outer)))
        assertNull(prefixFor("urn:z", listOf(outer, inner)))
    }
}
