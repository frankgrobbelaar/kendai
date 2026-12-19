package io.github.frankgrobbelaar.kendai.convert

import java.util.IdentityHashMap
import kotlin.math.roundToInt
import org.jsoup.nodes.Element
import org.jsoup.select.Evaluator
import org.jsoup.select.Selector

/**
 * What a chapter's CSS says of its elements, as far as a MOBI can show it ([MobiStyle]). It follows
 * the CSS a book commonly uses: rules whose selectors are element names, classes and ids, alone or
 * joined (`p.note`, `div.letter p`, `ol > li`, `h1, h2`), weighed and ordered as CSS weighs and
 * orders them, and each element's own `style`. Other selectors, and at-rules such as `@media`, are
 * passed over.
 */
internal class MobiStyles(private val sheets: List<MobiSheet>) {
    private val styles = IdentityHashMap<Element, MobiStyle>()

    /** How [element] looks: what its tag and CSS say, over what it takes from its parent. */
    fun of(element: Element): MobiStyle =
        styles.getOrPut(element) {
            val outer = element.parent()?.let(::of)?.inherited() ?: MobiStyle()
            val tag = element.normalName()
            // A book's own font size is the reader's to choose.
            outer.byTag(tag).with(declarationsOf(element), keepScale = tag in ROOTS)
        }

    /** The declarations that apply to [element], by property, each the one CSS would pick. */
    private fun declarationsOf(element: Element): Map<String, String> {
        val chosen = mutableMapOf<String, Pair<Int, String>>()
        fun choose(declarations: List<MobiSheet.Declaration>, specificity: Int) {
            for (declaration in declarations) {
                val weight = specificity + if (declaration.important) IMPORTANT else 0
                // Later rules win over earlier ones of the same weight.
                if (weight >= (chosen[declaration.property]?.first ?: 0)) {
                    chosen[declaration.property] = weight to declaration.value
                }
            }
        }
        for (sheet in sheets) {
            for (rule in sheet.rules) {
                if (element.`is`(rule.selector)) choose(rule.declarations, rule.specificity)
            }
        }
        if (element.hasAttr("style")) {
            choose(MobiSheet.declarationsIn(element.attr("style")), OWN)
        }
        return chosen.mapValues { it.value.second }
    }

    private companion object {
        /** Weights above any selector's: an element's own style, and `!important`. */
        const val OWN = 1_000_000
        const val IMPORTANT = 10_000_000
        val ROOTS = setOf("html", "body")
    }
}

/** A style sheet's rules, with only the selectors [MobiStyles] follows. */
internal class MobiSheet(css: String) {
    class Rule(val selector: Evaluator, val specificity: Int, val declarations: List<Declaration>)

    class Declaration(val property: String, val value: String, val important: Boolean)

    val rules: List<Rule> =
        blocksOf(css).flatMap { (prelude, body) ->
            // An at-rule's block, as `@media` or `@font-face` has, holds no rules for elements.
            if (prelude.startsWith("@")) return@flatMap emptyList()
            val declarations = declarationsIn(body)
            prelude
                .split(',')
                .map { it.trim() }
                .filter { SELECTOR.matches(it) }
                .map { Rule(Selector.evaluatorOf(it), specificityOf(it), declarations) }
        }

    companion object {
        /** The declarations in [text], a rule's body or an element's `style`, shorthands spread. */
        fun declarationsIn(text: String): List<Declaration> =
            text.split(';').flatMap { declaration ->
                val property = declaration.substringBefore(':', "").trim().lowercase()
                val value = declaration.substringAfter(':', "").trim().lowercase()
                val important = IMPORTANT.containsMatchIn(value)
                val plain = IMPORTANT.replace(value, "").trim()
                if (property.isEmpty() || plain.isEmpty()) emptyList()
                else spread(property, plain).map { (name, it) -> Declaration(name, it, important) }
            }

        /** A shorthand for margins or padding as the sides it sets; anything else as it is. */
        private fun spread(property: String, value: String): List<Pair<String, String>> {
            if (property != "margin" && property != "padding") return listOf(property to value)
            val values = value.split(SPACES)
            // One value for all four sides, two for top and bottom then the sides, and so on.
            val top = values[0]
            val right = values.getOrElse(1) { top }
            val bottom = values.getOrElse(2) { top }
            val left = values.getOrElse(3) { right }
            return listOf("top" to top, "right" to right, "bottom" to bottom, "left" to left).map {
                "$property-${it.first}" to it.second
            }
        }

        /**
         * Each block of [css] at its top level, with what comes before its brace; comments go, as
         * do at-rules without a block, such as `@import`.
         */
        private fun blocksOf(css: String): List<Pair<String, String>> {
            val text = COMMENT.replace(css.removePrefix("\uFEFF"), "")
            val blocks = mutableListOf<Pair<String, String>>()
            var start = 0
            while (true) {
                val open = text.indexOf('{', start)
                if (open < 0) break
                val close = closing(text, open)
                val prelude = text.substring(start, open).substringAfterLast(';').trim()
                blocks += prelude to text.substring(open + 1, close)
                start = close + 1
            }
            return blocks
        }

        /** Where the brace that closes the one at [open] is, or the end of [text] if none does. */
        private fun closing(text: String, open: Int): Int {
            var depth = 0
            for (i in open until text.length) {
                when (text[i]) {
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
            }
            return text.length
        }

        /** How much [selector] weighs: ids above classes, classes above element names. */
        private fun specificityOf(selector: String): Int =
            selector.count { it == '#' } * ID +
                selector.count { it == '.' } * CLASS +
                ELEMENT.findAll(selector).count()

        private const val ID = 10_000
        private const val CLASS = 100
        private val COMMENT = Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL)
        private val IMPORTANT = Regex("""!\s*important$""")
        private val SPACES = Regex("""\s+""")
        private const val NAME = """-?[a-zA-Z_][\w-]*"""
        private const val COMPOUND = """(?:(?:[a-zA-Z][\w-]*|\*)(?:[.#]$NAME)*|(?:[.#]$NAME)+)"""
        private val SELECTOR = Regex("""$COMPOUND(?:\s*>\s*$COMPOUND|\s+$COMPOUND)*""")
        private val ELEMENT = Regex("""(?:^|[\s>])[a-zA-Z]""")
    }
}

/**
 * How an element looks in a MOBI, as its tag and CSS say: what it takes from the element it's in
 * ([bold] to [indent]), and what's its own alone (the rest). Lengths are in ems.
 */
internal data class MobiStyle(
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    /** Its font size, as a multiple of the book's. */
    val scale: Float = 1f,
    /** Left, center, right or justify. */
    val align: String? = null,
    /** How far its first line is indented. */
    val indent: Float? = null,
    /** The space above and below it. */
    val above: Float? = null,
    val below: Float? = null,
    /** Its left margin and padding. */
    val left: Float = 0f,
    val breakBefore: Boolean = false,
    val breakAfter: Boolean = false,
    /** An ordered list's numbers, as HTML's `type` says them: 1, a, A, i or I. */
    val numbers: String? = null,
    /** A table cell's place in its row: top, middle or bottom. */
    val valign: String? = null,
    val border: Boolean = false,
) {
    /** The size of a `font` tag for this text: 1 to 7, 3 being the book's own. */
    val fontSize: Int
        get() = 1 + FONT_SIZES.count { scale >= it }

    /** How many `blockquote`s give its left margin, each an em. */
    val levels: Int
        get() = left.roundToInt().coerceIn(0, MAX_LEVELS)

    /** What an element inside this one starts from. */
    fun inherited() = MobiStyle(bold, italic, underline, strike, scale, align, indent)

    /** Text in tags that show this, once tags are added for what [style] turns on. */
    fun showing(style: MobiStyle) =
        copy(
            bold = bold || style.bold,
            italic = italic || style.italic,
            underline = underline || style.underline,
            strike = strike || style.strike,
            scale = style.scale,
        )

    /** This, in the element [tag], before its CSS: bold for `b`, italic for `em`, and so on. */
    fun byTag(tag: String) =
        when (tag) {
            in BOLD -> copy(bold = true)
            in ITALIC -> copy(italic = true)
            in UNDERLINE -> copy(underline = true)
            in STRIKE -> copy(strike = true)
            else -> this
        }

    /** This, with the [declarations] CSS gives its element; [keepScale] for the book's own size. */
    fun with(declarations: Map<String, String>, keepScale: Boolean = false): MobiStyle =
        withText(declarations, keepScale).withBox(declarations)

    /** What [d] says of the element's text, which the elements in it take too. */
    private fun withText(d: Map<String, String>, keepScale: Boolean): MobiStyle {
        val decoration = d["text-decoration-line"] ?: d["text-decoration"]
        val size = if (keepScale) null else d["font-size"]
        return copy(
            bold = d.read("font-weight", ::isBold) ?: bold,
            italic = d.read("font-style", ::isItalic) ?: italic,
            underline = decoration?.contains("underline") ?: underline,
            strike = decoration?.contains("line-through") ?: strike,
            scale = size?.let { scaleOf(it, scale) } ?: scale,
            align = d.read("text-align", ALIGNMENTS::get) ?: align,
            indent = d.read("text-indent", ::emsOf) ?: indent,
        )
    }

    /** What [d] says of the element alone: its margins, page breaks, numbers and border. */
    private fun withBox(d: Map<String, String>) =
        copy(
            above = d["margin-top"]?.let(::emsOf) ?: above,
            below = d["margin-bottom"]?.let(::emsOf) ?: below,
            left = listOfNotNull(d["margin-left"], d["padding-left"]).map { emsOf(it) ?: 0f }.sum(),
            breakBefore = isBreak(d["page-break-before"] ?: d["break-before"]),
            breakAfter = isBreak(d["page-break-after"] ?: d["break-after"]),
            numbers = (d["list-style-type"] ?: d["list-style"])?.let(::numbersOf),
            valign = d["vertical-align"]?.takeIf { it in VERTICAL },
            border = listOfNotNull(d["border"], d["border-style"]).any(::hasBorder),
        )

    private companion object {
        /** Where each font size starts, as a multiple of the book's: HTML's sizes 2 to 7. */
        val FONT_SIZES = floatArrayOf(0.72f, 0.91f, 1.06f, 1.31f, 1.75f, 2.5f)
        const val MAX_LEVELS = 10
        const val BOLD_WEIGHT = 600
        const val STEP = 1.2f
        const val PER_PX = 16f
        const val PER_PT = 12f
        const val PER_EX = 2f

        /** A percentage of the page's width, as a share of a line of some 40 ems. */
        const val PERCENT_PER_EM = 2.5f
        const val PERCENT = 100f
        val BOLD = setOf("b", "strong", "th", "h1", "h2", "h3", "h4", "h5", "h6")
        val ITALIC = setOf("i", "em", "cite", "dfn", "var")
        val UNDERLINE = setOf("u", "ins")
        val STRIKE = setOf("s", "strike", "del")
        val VERTICAL = setOf("top", "middle", "bottom")
        val ALIGNMENTS =
            mapOf(
                "left" to "left",
                "start" to "left",
                "center" to "center",
                "right" to "right",
                "end" to "right",
                "justify" to "justify",
            )
        val SIZE_KEYWORDS =
            mapOf(
                "xx-small" to 0.6f,
                "x-small" to 0.75f,
                "small" to 0.89f,
                "medium" to 1f,
                "large" to 1.2f,
                "x-large" to 1.5f,
                "xx-large" to 2f,
                "xxx-large" to 3f,
            )
        val NUMBERS =
            mapOf(
                "decimal" to "1",
                "lower-alpha" to "a",
                "lower-latin" to "a",
                "upper-alpha" to "A",
                "upper-latin" to "A",
                "lower-roman" to "i",
                "upper-roman" to "I",
            )
        val LENGTH = Regex("""(-?\d*\.?\d+)(em|rem|ex|px|pt|%)?""")

        fun isBold(weight: String): Boolean? =
            when (weight) {
                "bold",
                "bolder" -> true
                "normal",
                "lighter" -> false
                else -> weight.toIntOrNull()?.let { it >= BOLD_WEIGHT }
            }

        /** [parse] of the value of the property [name], if it has one. */
        fun <T> Map<String, String>.read(name: String, parse: (String) -> T?): T? =
            this[name]?.let(parse)

        fun isItalic(style: String) = style == "italic" || style == "oblique"

        fun isBreak(value: String?) = value in setOf("always", "page", "left", "right")

        fun hasBorder(value: String) =
            value.split(' ').none { it == "none" || it == "hidden" || it == "0" }

        fun numbersOf(value: String): String? = value.split(' ').firstNotNullOfOrNull(NUMBERS::get)

        /**
         * A font size, [value], as a multiple of the book's, in an element whose size is [outer].
         */
        fun scaleOf(value: String, outer: Float): Float? =
            SIZE_KEYWORDS[value]
                ?: when (value) {
                    "smaller" -> outer / STEP
                    "larger" -> outer * STEP
                    else ->
                        LENGTH.matchEntire(value)?.destructured?.let { (number, unit) ->
                            val n = number.toFloat()
                            when (unit) {
                                "em" -> outer * n
                                "%" -> outer * n / PERCENT
                                "ex" -> outer * n / PER_EX
                                "rem" -> n
                                "px" -> n / PER_PX
                                "pt" -> n / PER_PT
                                else -> null
                            }
                        }
                }

        /** A length, [value], in ems; null for `auto` or what isn't a length. */
        fun emsOf(value: String): Float? =
            LENGTH.matchEntire(value)?.destructured?.let { (number, unit) ->
                val n = number.toFloat()
                when (unit) {
                    "em",
                    "rem" -> n
                    "ex" -> n / PER_EX
                    "px" -> n / PER_PX
                    "pt" -> n / PER_PT
                    "%" -> n / PERCENT_PER_EM
                    else -> if (n == 0f) 0f else null
                }
            }
    }
}
