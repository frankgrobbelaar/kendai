package io.github.frankgrobbelaar.kendai.convert

/**
 * The media type of a picture, told from its first bytes rather than what a book says it is, or
 * null if it isn't one a book's pages can show.
 */
internal fun pictureTypeOf(bytes: ByteArray): String? =
    when {
        bytes.startsWith(JPEG) -> "image/jpeg"
        bytes.startsWith(PNG) -> "image/png"
        bytes.startsWith(GIF) -> "image/gif"
        bytes.startsWith(RIFF) && bytes.startsWith(WEBP, at = 8) -> "image/webp"
        bytes.startsWith(BMP) -> "image/bmp"
        else -> null
    }

/** The extension of a picture's file, for its media [type]. */
internal fun extensionOf(type: String): String =
    when (type) {
        "image/png" -> "png"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        "image/bmp" -> "bmp"
        else -> "jpg"
    }

private fun ByteArray.startsWith(prefix: ByteArray, at: Int = 0): Boolean =
    size >= at + prefix.size && prefix.indices.all { this[at + it] == prefix[it] }

private fun magic(text: String) = text.toByteArray(Charsets.ISO_8859_1)

private val JPEG = magic("ÿØÿ")
private val PNG = magic("\u0089PNG")
private val GIF = magic("GIF8")
private val RIFF = magic("RIFF")
private val WEBP = magic("WEBP")
private val BMP = magic("BM")
