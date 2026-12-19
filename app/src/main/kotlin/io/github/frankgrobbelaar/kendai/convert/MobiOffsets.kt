package io.github.frankgrobbelaar.kendai.convert

/** A link in the text that points at [key]'s place, or at [fallback]'s if the book has no [key]. */
internal class MobiLink(val key: String, val fallback: String)

/** A MOBI's text as bytes, and where each place a link can point at fell in them, by key. */
internal class MobiText(val bytes: ByteArray, val places: Map<String, Int>) {
    /** The byte [link] points at: its place, else its fallback's, else the start. */
    fun placeOf(link: MobiLink): Int = places[link.key] ?: places[link.fallback] ?: 0
}

/**
 * The marks a MOBI's text has before it's written, and what they come to once every byte has its
 * place. An anchor mark ([anchor]) says where a link can point; a link mark ([link]) stands in
 * `filepos=` for the ten digits of the byte it points at, which are as wide as any place is, so
 * filling them in moves nothing.
 */
internal object MobiOffsets {
    private const val ANCHOR_START = '\uE000'
    private const val ANCHOR_END = '\uE001'
    private const val LINK = '\uE002'
    private const val DIGITS = 10

    /** The mark for a place called [key]. */
    fun anchor(key: String): String = "$ANCHOR_START${withoutMarks(key)}$ANCHOR_END"

    /** Whether [text] starts with an anchor's mark. */
    fun isAnchor(text: String): Boolean = text.startsWith(ANCHOR_START)

    /** The mark for the link at [index] among the links. */
    fun link(index: Int): String = "$LINK${index.toString().padStart(DIGITS, '0')}"

    /** [text] without the characters the marks are made of, which a book never means. */
    fun withoutMarks(text: String): String =
        if (text.none(::isMark)) text else text.filterNot(::isMark)

    private fun isMark(c: Char) = c == ANCHOR_START || c == ANCHOR_END || c == LINK

    /**
     * [text] as bytes, its anchors taken out and each link's `filepos` filled in with where its
     * anchor fell, counted in bytes of UTF-8 from the start.
     */
    fun resolve(text: String, links: List<MobiLink>, tick: () -> Unit = {}): MobiText {
        val out = Bytes(text.length + text.length / 2)
        val places = mutableMapOf<String, Int>()
        val patches = mutableListOf<Pair<Int, Int>>()
        var at = 0
        while (at < text.length) {
            tick()
            val next =
                text.indexOfAny(charArrayOf(ANCHOR_START, LINK), at).let {
                    if (it < 0) text.length else it
                }
            out.add(text.substring(at, next).toByteArray())
            if (next == text.length) break
            if (text[next] == ANCHOR_START) {
                val end = text.indexOf(ANCHOR_END, next)
                places.putIfAbsent(text.substring(next + 1, end), out.size)
                at = end + 1
            } else {
                patches += out.size to text.substring(next + 1, next + 1 + DIGITS).toInt()
                out.add(ByteArray(DIGITS))
                at = next + 1 + DIGITS
            }
        }
        val resolved = MobiText(out.toByteArray(), places)
        for ((position, index) in patches) {
            val place = resolved.placeOf(links[index])
            place.toString().padStart(DIGITS, '0').toByteArray().copyInto(resolved.bytes, position)
        }
        return resolved
    }
}
