package io.github.frankgrobbelaar.kendai.convert

import org.jsoup.parser.Parser

/**
 * One of the web's markup languages, as far as a book keeps it: the elements it keeps and the
 * attributes it keeps on any of them, each name as it's written, whatever case a page writes it in.
 * An element written `old=new` is kept as the other, as an old one is as the one that replaced it.
 * Any other element gives way to what's in it, but one that's dropped goes with what's in it.
 * Nothing kept runs or fetches anything, but for links, pictures and styles, which [BodyCopy] looks
 * at itself.
 */
internal class Markup(
    /** The namespace its elements are in. */
    val namespace: String,
    elements: String,
    attributes: String,
    dropped: String = "",
) {
    private val elements =
        namesIn(elements).associate {
            it.substringBefore('=').lowercase() to it.substringAfter('=')
        }
    private val attributes = namesIn(attributes).associateBy { it.lowercase() }
    private val dropped = namesIn("$dropped $EVERYWHERE").mapTo(mutableSetOf()) { it.lowercase() }

    /** The kept element called [name], as it's written, or null if it isn't kept. */
    fun element(name: String): String? = elements[name.lowercase()]

    /** The kept attribute called [name], as it's written, or null if it isn't kept. */
    fun attribute(name: String): String? = attributes[name.lowercase()]

    /** Whether the element called [name] goes with everything in it. */
    fun drops(name: String): Boolean = name.lowercase() in dropped

    companion object {
        /**
         * The elements a document is written in, and the attributes that say how they look,
         * including what a page hides, as a browser keeps it hidden, and older pages' alignment.
         * Old elements are kept as their new ones: `<center>` as a div, which [BodyCopy] centres,
         * and `<xmp>`, `<listing>` and `<plaintext>` as `<pre>`.
         */
        val HTML =
            Markup(
                Parser.NamespaceHtml,
                elements =
                    """
                    a abbr address article aside b bdi bdo blockquote br caption cite code col
                    colgroup data dd del details dfn div dl dt em figcaption figure footer h1 h2 h3
                    h4 h5 h6 header hgroup hr i img ins kbd li main mark menu nav ol p pre q rb rp
                    rt rtc ruby s samp section small span strong sub summary sup table tbody td
                    tfoot th thead time tr u ul var wbr tt=code strike=s center=div xmp=pre
                    listing=pre plaintext=pre
                    """,
                attributes =
                    """
                    id class title lang dir style hidden align valign alt width height colspan
                    rowspan scope span start reversed type value datetime open
                    """,
            )

        /**
         * Drawings: shapes, text, paint, clipping and filters, but nothing that moves. A link in a
         * drawing is kept as a group, or a span of its words in them ([BodyCopy]): one that leads
         * nowhere would still take a tap.
         */
        val SVG =
            Markup(
                Parser.NamespaceSvg,
                elements =
                    """
                    svg g defs symbol use image switch a=g path rect circle ellipse line polyline
                    polygon text tspan textPath linearGradient radialGradient stop pattern clipPath
                    mask marker filter feBlend feColorMatrix feComponentTransfer feComposite
                    feConvolveMatrix feDiffuseLighting feDisplacementMap feDistantLight
                    feDropShadow feFlood feFuncA feFuncB feFuncG feFuncR feGaussianBlur feMerge
                    feMergeNode feMorphology feOffset fePointLight feSpecularLighting feSpotLight
                    feTile feTurbulence
                    """,
                attributes =
                    """
                    id class style lang transform x y x1 y1 x2 y2 cx cy r rx ry fx fy fr width
                    height d points pathLength viewBox preserveAspectRatio offset dx dy rotate
                    textLength lengthAdjust startOffset method spacing side refX refY markerWidth
                    markerHeight markerUnits orient patternUnits patternContentUnits
                    patternTransform gradientUnits gradientTransform spreadMethod clipPathUnits
                    maskUnits maskContentUnits filterUnits primitiveUnits in in2 result mode
                    operator k1 k2 k3 k4 values type tableValues slope intercept amplitude exponent
                    stdDeviation edgeMode baseFrequency numOctaves seed stitchTiles scale
                    xChannelSelector yChannelSelector radius surfaceScale diffuseConstant
                    specularConstant specularExponent kernelUnitLength kernelMatrix order divisor
                    bias targetX targetY preserveAlpha azimuth elevation pointsAtX pointsAtY
                    pointsAtZ limitingConeAngle fill fill-opacity fill-rule stroke stroke-width
                    stroke-opacity stroke-linecap stroke-linejoin stroke-dasharray
                    stroke-dashoffset stroke-miterlimit opacity color display visibility overflow
                    clip-path clip-rule mask filter marker-start marker-mid marker-end stop-color
                    stop-opacity flood-color flood-opacity lighting-color font-family font-size
                    font-style font-weight font-variant font-stretch text-anchor dominant-baseline
                    alignment-baseline baseline-shift letter-spacing word-spacing text-decoration
                    writing-mode direction unicode-bidi vector-effect paint-order shape-rendering
                    text-rendering image-rendering color-interpolation color-interpolation-filters
                    transform-origin
                    """,
                // Animations can set a link to a script; a foreign object holds a page of its
                // own. A description and metadata are never drawn.
                dropped =
                    """
                    foreignObject animate animateMotion animateTransform animateColor set discard
                    desc metadata
                    """,
            )

        /** Equations, as MathML Core draws them. */
        val MATHML =
            Markup(
                Parser.NamespaceMathml,
                elements =
                    """
                    math maction menclose merror mfenced mfrac mi mmultiscripts mn mo mover
                    mpadded mphantom mprescripts mroot mrow ms mspace msqrt mstyle msub msubsup
                    msup mtable mtd mtext mtr munder munderover none semantics
                    """,
                attributes =
                    """
                    id class style lang dir display displaystyle scriptlevel mathvariant mathsize
                    mathcolor mathbackground accent accentunder align bevelled close columnalign
                    columnlines columnspacing columnspan denomalign depth fence form frame
                    framespacing height largeop linethickness lspace maxsize minsize movablelimits
                    notation numalign open rowalign rowlines rowspacing rowspan rspace separator
                    separators stretchy symmetric voffset width alttext
                    """,
                // An equation's other forms, for programs rather than readers.
                dropped = "annotation annotation-xml",
            )

        /** The language whose elements are in [namespace], or null for any other. */
        fun of(namespace: String): Markup? =
            when (namespace) {
                Parser.NamespaceHtml -> HTML
                Parser.NamespaceSvg -> SVG
                Parser.NamespaceMathml -> MATHML
                else -> null
            }
    }
}

/**
 * What goes with everything in it, in any language and under any namespace prefix: what runs, what
 * plays or asks for input, frames, image maps, and what a page keeps for itself, such as its title.
 */
private const val EVERYWHERE =
    "script style template iframe frame frameset embed input select textarea source track map " +
        "area datalist title"

private val SPACES = Regex("\\s+")

/** The names in [names], a list of them with spaces and line breaks between. */
private fun namesIn(names: String): List<String> = names.split(SPACES).filter { it.isNotEmpty() }
