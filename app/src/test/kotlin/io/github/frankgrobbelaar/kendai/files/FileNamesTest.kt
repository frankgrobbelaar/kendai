package io.github.frankgrobbelaar.kendai.files

import org.junit.Assert.assertEquals
import org.junit.Test

/** File names any storage takes, fitted and numbered, as renaming and copying books give them. */
class FileNamesTest {
    @Test
    fun `what FAT, exFAT and SMB won't take becomes what's nearest`() {
        assertEquals("Holmes - The Hound", cleanName("Holmes: The Hound"))
        assertEquals("AC-DC - 'Live' at Donington", cleanName("AC/DC: \"Live\" at Donington"))
        assertEquals("What now", cleanName("  What now?.. "))
        assertEquals("Hidden", cleanName(".Hidden"))
        assertEquals("Tab and line", cleanName("Tab\tand\nline"))
        assertEquals(setOf(':', '?'), badCharactersIn("Holmes: Who?"))
    }

    @Test
    fun `a file moved from a server that takes more is named as any storage takes`() {
        assertEquals("Holmes - The Hound.epub", portableName("Holmes: The Hound?.epub"))
        assertEquals("Kokoro.epub", portableName("Kokoro.epub"))
        assertEquals(255, portableName("é".repeat(200) + ".epub").toByteArray().size)
        // Nothing left of it but what no storage takes: as it is, for its storage to say.
        assertEquals("??.epub", portableName("??.epub"))
    }

    @Test
    fun `a long name is cut short to fit, keeping its extension and number`() {
        val long = "é".repeat(200)

        val fitted = fittedName(long, "epub", " (1)")

        assertEquals(255, fitted.toByteArray().size)
        assertEquals(true, fitted.endsWith("é (1).epub"))
        // Never in the middle of a character, as an emoji is two.
        val emoji = fittedName("😀".repeat(100), "epub")
        assertEquals(true, emoji.removeSuffix(".epub").chunked(2).all { it == "😀" })
    }

    @Test
    fun `a long name is cut between characters as they're seen, never inside one`() {
        // An é written as an e and its accent, three bytes in all: the last e that fits goes too.
        val accented = "e\u0301"
        assertEquals(accented.repeat(83) + ".epub", fittedName(accented.repeat(100), "epub"))
        // A flag is two letters of four bytes each, and half of the last fits.
        val japan = "🇯🇵"
        assertEquals(
            "Japan " + japan.repeat(30) + ".epub",
            fittedName("Japan " + japan.repeat(40), "epub"),
        )
        // A family is three people joined, 18 bytes in all, and most of the last fits.
        val family = "👨\u200D👩\u200D👧"
        assertEquals(family.repeat(13) + ".epub", fittedName(family.repeat(20), "epub"))
    }

    @Test
    fun `a name that's taken, in any case, gets the first number free`() {
        val taken = setOf("kokoro.epub", "kokoro (1).epub")

        assertEquals("Kokoro (2).epub", freeName("Kokoro.epub", taken))
        assertEquals("Botchan.epub", freeName("Botchan.epub", taken))
        assertEquals("README (1)", freeName("README", setOf("readme")))
        assertEquals("epub", extensionOf("Kokoro.epub"))
        assertEquals("", extensionOf(".hidden"))
        assertEquals("Kokoro", baseOf("Kokoro.epub"))
    }
}
