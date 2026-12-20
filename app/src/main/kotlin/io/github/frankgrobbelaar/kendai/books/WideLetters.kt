package io.github.frankgrobbelaar.kendai.books

/**
 * Unicode 16.0.0's East Asian Width table's Wide and Fullwidth letters, as Chinese, Japanese and
 * Korean are written, which take two columns of a fixed-width font, as ranges: each pair of code
 * points a range's first and last, in order. Made with Python's unicodedata.
 */
private const val WIDE_RANGES =
    "\u1100\u115F\u231A\u231B\u2329\u232A\u23E9\u23EC\u23F0\u23F0\u23F3\u23F3\u25FD\u25FE" +
        "\u2614\u2615\u2630\u2637\u2648\u2653\u267F\u267F\u268A\u268F\u2693\u2693\u26A1\u26A1" +
        "\u26AA\u26AB\u26BD\u26BE\u26C4\u26C5\u26CE\u26CE\u26D4\u26D4\u26EA\u26EA\u26F2\u26F3" +
        "\u26F5\u26F5\u26FA\u26FA\u26FD\u26FD\u2705\u2705\u270A\u270B\u2728\u2728\u274C\u274C" +
        "\u274E\u274E\u2753\u2755\u2757\u2757\u2795\u2797\u27B0\u27B0\u27BF\u27BF\u2B1B\u2B1C" +
        "\u2B50\u2B50\u2B55\u2B55\u2E80\u2E99\u2E9B\u2EF3\u2F00\u2FD5\u2FF0\u303E\u3041\u3096" +
        "\u3099\u30FF\u3105\u312F\u3131\u318E\u3190\u31E5\u31EF\u321E\u3220\u3247\u3250\uA48C" +
        "\uA490\uA4C6\uA960\uA97C\uAC00\uD7A3\uF900\uFAFF\uFE10\uFE19\uFE30\uFE52\uFE54\uFE66" +
        "\uFE68\uFE6B\uFF01\uFF60\uFFE0\uFFE6\uD81B\uDFE0\uD81B\uDFE4\uD81B\uDFF0\uD81B\uDFF1" +
        "\uD81C\uDC00\uD821\uDFF7\uD822\uDC00\uD823\uDCD5\uD823\uDCFF\uD823\uDD08" +
        "\uD82B\uDFF0\uD82B\uDFF3\uD82B\uDFF5\uD82B\uDFFB\uD82B\uDFFD\uD82B\uDFFE" +
        "\uD82C\uDC00\uD82C\uDD22\uD82C\uDD32\uD82C\uDD32\uD82C\uDD50\uD82C\uDD52" +
        "\uD82C\uDD55\uD82C\uDD55\uD82C\uDD64\uD82C\uDD67\uD82C\uDD70\uD82C\uDEFB" +
        "\uD834\uDF00\uD834\uDF56\uD834\uDF60\uD834\uDF76\uD83C\uDC04\uD83C\uDC04" +
        "\uD83C\uDCCF\uD83C\uDCCF\uD83C\uDD8E\uD83C\uDD8E\uD83C\uDD91\uD83C\uDD9A" +
        "\uD83C\uDE00\uD83C\uDE02\uD83C\uDE10\uD83C\uDE3B\uD83C\uDE40\uD83C\uDE48" +
        "\uD83C\uDE50\uD83C\uDE51\uD83C\uDE60\uD83C\uDE65\uD83C\uDF00\uD83C\uDF20" +
        "\uD83C\uDF2D\uD83C\uDF35\uD83C\uDF37\uD83C\uDF7C\uD83C\uDF7E\uD83C\uDF93" +
        "\uD83C\uDFA0\uD83C\uDFCA\uD83C\uDFCF\uD83C\uDFD3\uD83C\uDFE0\uD83C\uDFF0" +
        "\uD83C\uDFF4\uD83C\uDFF4\uD83C\uDFF8\uD83D\uDC3E\uD83D\uDC40\uD83D\uDC40" +
        "\uD83D\uDC42\uD83D\uDCFC\uD83D\uDCFF\uD83D\uDD3D\uD83D\uDD4B\uD83D\uDD4E" +
        "\uD83D\uDD50\uD83D\uDD67\uD83D\uDD7A\uD83D\uDD7A\uD83D\uDD95\uD83D\uDD96" +
        "\uD83D\uDDA4\uD83D\uDDA4\uD83D\uDDFB\uD83D\uDE4F\uD83D\uDE80\uD83D\uDEC5" +
        "\uD83D\uDECC\uD83D\uDECC\uD83D\uDED0\uD83D\uDED2\uD83D\uDED5\uD83D\uDED7" +
        "\uD83D\uDEDC\uD83D\uDEDF\uD83D\uDEEB\uD83D\uDEEC\uD83D\uDEF4\uD83D\uDEFC" +
        "\uD83D\uDFE0\uD83D\uDFEB\uD83D\uDFF0\uD83D\uDFF0\uD83E\uDD0C\uD83E\uDD3A" +
        "\uD83E\uDD3C\uD83E\uDD45\uD83E\uDD47\uD83E\uDDFF\uD83E\uDE70\uD83E\uDE7C" +
        "\uD83E\uDE80\uD83E\uDE89\uD83E\uDE8F\uD83E\uDEC6\uD83E\uDECE\uD83E\uDEDC" +
        "\uD83E\uDEDF\uD83E\uDEE9\uD83E\uDEF0\uD83E\uDEF8\uD840\uDC00\uD87F\uDFFD" +
        "\uD880\uDC00\uD8BF\uDFFD"

/** [WIDE_RANGES]'s code points: each range's first, then its last. */
private val WIDE: IntArray = WIDE_RANGES.codePoints().toArray()

/** Whether [codePoint] is a wide letter, taking two columns, as Unicode's table says. */
internal fun isWide(codePoint: Int): Boolean {
    // Inside a range, an odd number of the ranges' firsts and lasts come before it.
    val at = WIDE.binarySearch(codePoint)
    return at >= 0 || (-at - 1) % 2 == 1
}

/**
 * How many columns [codePoint] takes in a guide: none if it's a mark that combines with the letter
 * before it (Mn, Me), as kana's voiced sound marks, which Unicode's table calls wide, or a format
 * character (Cf), as a joiner is, as wcwidth counts them, but for the soft hyphen, which it counts
 * as one; two if it's wide, as Unicode says; else one.
 */
internal fun columnsOf(codePoint: Int): Int {
    val type = Character.getType(codePoint).toByte()
    return when {
        type == Character.NON_SPACING_MARK ||
            type == Character.ENCLOSING_MARK ||
            type == Character.FORMAT -> 0
        isWide(codePoint) -> 2
        else -> 1
    }
}
