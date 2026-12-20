package io.github.frankgrobbelaar.kendai.places

import io.github.frankgrobbelaar.kendai.library.BookFormat
import java.security.MessageDigest

/**
 * The key a guide's places, bookmarks and highlights are kept by while it's read as a book, in
 * Readium's reader, made from the guide's [fingerprint]: one of their own, so they never mix with
 * the guide reader's, kept by its lines under the fingerprint, which the library's progress follows
 * alone. A hash, as long as a fingerprint, it's the same on every device, and sync carries it as it
 * does a book's.
 */
fun asBookKeyOf(fingerprint: String): String =
    MessageDigest.getInstance("SHA-256")
        .digest((AS_BOOK + fingerprint).toByteArray())
        .joinToString("") { "%02x".format(it) }
        .take(KEY_LENGTH)

/**
 * What reading in kendai is kept by for the book with [fingerprint], in [format]: its fingerprint,
 * and a guide's key as a book too ([asBookKeyOf]).
 */
fun readingKeysOf(fingerprint: String, format: BookFormat?): List<String> =
    if (format == BookFormat.Txt) listOf(fingerprint, asBookKeyOf(fingerprint))
    else listOf(fingerprint)

/** What a guide's key as a book is made from besides its fingerprint, so it's no other key. */
private const val AS_BOOK = "kendai, read as a book: "

/** As long as a fingerprint, which sync takes it for. */
private const val KEY_LENGTH = 32
