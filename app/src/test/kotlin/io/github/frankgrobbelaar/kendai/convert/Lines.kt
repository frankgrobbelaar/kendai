package io.github.frankgrobbelaar.kendai.convert

/** [lines], each ended with a line feed, as on Unix. */
internal fun unixLines(vararg lines: String): String = lines.joinToString("") { "$it\n" }

/** [lines], each ended with a carriage return and a line feed, as on Windows. */
internal fun windowsLines(vararg lines: String): String = lines.joinToString("") { "$it\r\n" }
