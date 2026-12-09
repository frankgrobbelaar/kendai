package io.github.frankgrobbelaar.kendai.convert

import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

/** The file called [name] in [web] packed as an EPUB, as text. */
internal fun entryOf(web: WebBook, name: String): String {
    val epub = ByteArrayOutputStream().also { EpubPacker.pack(web, it) }.toByteArray()
    return ZipInputStream(epub.inputStream()).use { zip ->
        // Reading on from the entry found.
        check(generateSequence { zip.nextEntry }.any { it.name == name }) { "No $name" }
        zip.readBytes().decodeToString()
    }
}
