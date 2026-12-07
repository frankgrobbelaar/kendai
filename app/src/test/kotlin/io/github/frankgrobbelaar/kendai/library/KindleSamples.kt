package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.library.KindleRecords.Entry
import io.github.frankgrobbelaar.kendai.library.KindleRecords.NONE
import io.github.frankgrobbelaar.kendai.library.KindleRecords.PALMDOC
import io.github.frankgrobbelaar.kendai.library.KindleRecords.Tag
import io.github.frankgrobbelaar.kendai.library.KindleRecords.base32
import io.github.frankgrobbelaar.kendai.library.KindleRecords.database
import io.github.frankgrobbelaar.kendai.library.KindleRecords.flows
import io.github.frankgrobbelaar.kendai.library.KindleRecords.headers
import io.github.frankgrobbelaar.kendai.library.KindleRecords.index
import io.github.frankgrobbelaar.kendai.library.KindleRecords.number
import io.github.frankgrobbelaar.kendai.library.KindleRecords.putU32
import io.github.frankgrobbelaar.kendai.library.KindleRecords.stringOffsets
import io.github.frankgrobbelaar.kendai.library.KindleRecords.text
import io.github.frankgrobbelaar.kendai.library.KindleRecords.textRecords
import java.io.File

/** Kindle books made up for tests, one of each kind: MOBI, AZW3, and both in one file. */
internal object KindleSamples {
    /** Where a [mobi] book's links and contents point, by byte of its text, and its picture. */
    class MobiPlaces(val contents: Int, val one: Int, val here: Int, val two: Int, val picture: Int)

    /**
     * A MOBI book for older Kindles, A Tale of Two Cities: a contents page, then two chapters, with
     * a picture, links, a guide and Mobipocket's odd markup, its [text] in records compressed by
     * [compression], with an index of its contents and its details in EXTH records. [encryption]
     * other than 0 locks it. The index has [nested] more lines, each under the one before, or, if
     * [damagedContents], can't be read.
     */
    fun mobi(
        file: File,
        encryption: Int = 0,
        compression: Int = PALMDOC,
        text: String = mobiText(),
        nested: Int = 0,
        damagedContents: Boolean = false,
    ): MobiPlaces {
        val (records, places) =
            mobiPart(encryption, compression, text) { mobiContents(it, nested, damagedContents) }
        file.writeBytes(database(records))
        return places
    }

    private fun mobiPart(
        encryption: Int,
        compression: Int,
        template: String = mobiText(),
        contents: (List<Int>) -> List<ByteArray> = { mobiContents(it) },
    ): Pair<List<ByteArray>, MobiPlaces> {
        val sized = template.replace(Regex("@\\d"), "0".repeat(10))
        val places =
            listOf("<p>Contents", "<h2>Chapter One", "<p><a name", "<h2>Chapter Two").map { marker
                ->
                sized.substring(0, sized.indexOf(marker)).toByteArray().size
            }
        var text = template
        places.forEachIndexed { i, place ->
            text = text.replace("@${i + 1}", "%010d".format(place))
        }
        val bytes = text.toByteArray()
        val records =
            if (compression == PALMDOC) textRecords(bytes, extraFlags = 0b11)
            else textRecords(bytes, extraFlags = 0b11) { it }
        val ncx = contents(places.drop(1))
        val picture = 1 + records.size + ncx.size
        val headers =
            headers(
                textLength = bytes.size,
                textRecords = records.size,
                compression = compression,
                encryption = encryption,
                fullName = "A Tale of Two Cities",
                locale = 0x40C,
                firstResource = picture,
                extraFlags = 0b11,
                ncx = 1 + records.size,
                exth =
                    listOf(
                        text(100, "Charles Dickens"),
                        text(100, "Hablot K. Browne"),
                        text(104, "9780141439600"),
                        text(106, "1859"),
                        number(201, 0),
                    ),
            )
        val all = listOf(headers) + records + ncx + listOf(Samples.PNG)
        return all to MobiPlaces(places[0], places[1], places[2], places[3], picture)
    }

    /**
     * The index of a MOBI book's contents: its two chapters at the first and last of [places], and
     * a place in the first between them, a line under it; then [nested] lines at the second
     * chapter, each under the one before. If [damaged], its count of control bytes is nonsense.
     */
    private fun mobiContents(
        places: List<Int>,
        nested: Int = 0,
        damaged: Boolean = false,
    ): List<ByteArray> {
        val labels = listOf("Chapter One", "A place", "Chapter Two") + List(nested) { "Level $it" }
        val labelAt = stringOffsets(labels)
        val records =
            index(
                listOf(Tag(1, 1, 0x01), Tag(2, 1, 0x02), Tag(3, 1, 0x04), Tag(4, 1, 0x08)),
                labels.indices.map { i ->
                    val depth = if (i < 3) i % 2 else i - 2
                    Entry(
                        "$i",
                        mapOf(
                            1 to listOf(places[minOf(i, 2)]),
                            2 to listOf(9),
                            3 to listOf(labelAt[i]),
                            4 to listOf(depth),
                        ),
                    )
                },
                labels,
            )
        if (damaged) {
            val tags = String(records.first(), Charsets.ISO_8859_1).indexOf("TAGX")
            records.first().putU32(tags + 8, NONE)
        }
        return records
    }

    /**
     * A MOBI book's text, its `filepos` links to be filled in: @1 is the contents page, @2 the
     * first chapter, @3 a place in it and @4 the second chapter. [wrapper] is opened round all of
     * it and never closed, as some books' `<font>` is, and the first chapter holds its long
     * paragraph [paragraphs] times.
     */
    fun mobiText(wrapper: String = "", paragraphs: Int = 1): String =
        """<html><head><guide><reference type="toc" title="Contents" filepos=@1 /></guide>""" +
            "</head><body>$wrapper<p>Contents</p><p><a filepos=@2>One</a></p>" +
            "<p><a filepos=@4>Two</a></p><mbp:pagebreak/>" +
            """<h2>Chapter One</h2><p height="1em" width="2em">A dark night.<br></br>Stormy.</p>""" +
            "<p>${"Café and “quotes”, again. ".repeat(160)}</p>".repeat(paragraphs) +
            """<p><a name="here"/>A place to come back to, <a href="#here">here</a>.</p>""" +
            """<p><img recindex="00001" /></p><mbp:pagebreak></mbp:pagebreak>""" +
            "<h2>Chapter Two</h2><p>The end; <a filepos=@2>back to one</a>.</p></body></html>"

    /** A font, as far as its first bytes go: TrueType's. */
    val FONT: ByteArray = byteArrayOf(0, 1, 0, 0) + "a font".repeat(300).toByteArray()

    /** Where the [azw3] book's second part starts in its second file's fragment, in bytes. */
    val SECOND_PART: Int = SECOND_FRAGMENT.indexOf("<p class=\"second\">")

    /**
     * An AZW3 book for newer Kindles, Two Files: two files, each a skeleton with a fragment to put
     * in it, a stylesheet with a font, and an SVG picture showing a picture, all linked with
     * `kindle:` addresses, with an index of its contents and its details in EXTH records. The
     * second file ends with [extra]; the font can't be read if [damagedFont].
     */
    fun azw3(
        file: File,
        exth: List<Pair<Int, ByteArray>> = KF8_EXTH,
        extra: String = "",
        damagedFont: Boolean = false,
    ): File {
        file.writeBytes(database(kf8Part(exth, extra, damagedFont) { flows -> flows + 1 }))
        return file
    }

    /** Where a [combo] book's newer part says its picture and font are. */
    enum class Resources {
        /** Its own, after its flows. */
        Own,

        /** Among the older part's, as its first resource is a record that isn't one. */
        Shared,

        /** Among the older part's, as it doesn't say. */
        Unsaid,
    }

    /**
     * A MOBI book made for older and newer Kindles alike: a [mobi] book, then the [azw3] book's
     * part, after a boundary. The newer part's picture and font are where [resources] says.
     */
    fun combo(file: File, resources: Resources = Resources.Own): File {
        val (older, places) = mobiPart(encryption = 0, compression = PALMDOC)
        val own = resources == Resources.Own
        val olderRecords = if (own) older else older + font(FONT)
        val boundary = olderRecords.size + 1
        val newer =
            kf8Part(KF8_EXTH) { flows ->
                when (resources) {
                    Resources.Own -> flows + 1
                    Resources.Shared -> places.picture
                    Resources.Unsaid -> NONE
                }
            }
        val records =
            listOf(withBoundary(olderRecords.first(), boundary)) +
                olderRecords.drop(1) +
                listOf("BOUNDARY".toByteArray()) +
                (if (own) newer else newer.dropLast(2))
        file.writeBytes(database(records))
        return file
    }

    private val KF8_EXTH =
        listOf(text(503, "Two Files"), text(100, "Ada Lovelace"), text(524, "fr"), number(201, 0))

    /**
     * The records of a KF8 part, counted from its headers: its text, its indexes of skeletons,
     * fragments and contents, its flows, then its picture and font. [firstResource] gives the
     * headers' first resource from where its flows are; the picture is the record after. The second
     * file ends with [extra], and the font can't be read if [damagedFont].
     */
    private fun kf8Part(
        exth: List<Pair<Int, ByteArray>>,
        extra: String = "",
        damagedFont: Boolean = false,
        firstResource: (Int) -> Int,
    ): List<ByteArray> {
        val second = SECOND_FRAGMENT.replace("</div>", "$extra</div>")
        val files = listOf(FIRST_SKELETON to firstFragment(), SECOND_SKELETON to second)
        val flow = files.joinToString("") { (skeleton, fragment) -> skeleton + fragment }
        val text = (flow + STYLES + SVG).toByteArray()
        val records = textRecords(text, extraFlags = 0b11)
        val skeletons = skeletonIndex(files)
        val fragments = fragmentIndex(files)
        val ncx = kf8Contents()
        val skeletonsAt = 1 + records.size
        val fragmentsAt = skeletonsAt + skeletons.size
        val ncxAt = fragmentsAt + fragments.size
        val flowsAt = ncxAt + ncx.size
        val headers =
            headers(
                textLength = text.size,
                textRecords = records.size,
                version = 8,
                firstResource = firstResource(flowsAt),
                extraFlags = 0b11,
                ncx = ncxAt,
                fragments = fragmentsAt,
                skeletons = skeletonsAt,
                flows = flowsAt,
                exth = exth,
            )
        val flowEnds = listOf(flow.length, flow.length + STYLES.length, text.size)
        return listOf(headers) +
            records +
            skeletons +
            fragments +
            ncx +
            listOf(flows(flowEnds), Samples.PNG, font(FONT, damaged = damagedFont))
    }

    /** [font] as a KF8 font record; a [damaged] one says its data starts past its end. */
    private fun font(font: ByteArray, damaged: Boolean = false): ByteArray =
        KindleRecords.font(font).apply { if (damaged) putU32(12, size + 1) }

    /** Where each of [files] starts in the first flow: each skeleton, then its fragment. */
    private fun startsOf(files: List<Pair<String, String>>): List<Int> =
        files.runningFold(0) { at, (skeleton, fragment) -> at + skeleton.length + fragment.length }

    /** The index of the skeletons of [files]: how many fragments each has, and where it is. */
    private fun skeletonIndex(files: List<Pair<String, String>>): List<ByteArray> {
        val starts = startsOf(files)
        return index(
            listOf(Tag(1, 1, 0x03), Tag(6, 2, 0x0C)),
            files.mapIndexed { i, (skeleton, _) ->
                // Books give each skeleton's place twice; a count of three takes a count of bytes.
                val place = List(i + 2) { listOf(starts[i], skeleton.length) }.flatten()
                Entry("SKEL%010d".format(i), mapOf(1 to listOf(1), 6 to place))
            },
        )
    }

    /**
     * The index of the fragments of [files]: where each goes, counted as the whole text would be
     * once it's in, which file it's in, and how long it is.
     */
    private fun fragmentIndex(files: List<Pair<String, String>>): List<ByteArray> {
        val starts = startsOf(files)
        val selectors = listOf("P-//*[@aid='0']", "P-//*[@id='two']")
        val selectorAt = stringOffsets(selectors)
        return index(
            listOf(Tag(2, 1, 0x01), Tag(3, 1, 0x02), Tag(4, 1, 0x04), Tag(6, 2, 0x08)),
            files.mapIndexed { i, (skeleton, fragment) ->
                val insert = starts[i] + skeleton.indexOf("</body>")
                val values =
                    mapOf(
                        2 to listOf(selectorAt[i]),
                        3 to listOf(i),
                        4 to listOf(i),
                        6 to listOf(0, fragment.length),
                    )
                Entry("%010d".format(insert), values)
            },
            selectors,
        )
    }

    /** The index of a KF8 book's contents: two chapters, and the second's second part under it. */
    private fun kf8Contents(): List<ByteArray> {
        val labels = listOf("Chapter One", "Chapter Two", "The second part")
        val labelAt = stringOffsets(labels)
        val second =
            mapOf(
                3 to listOf(labelAt[2]),
                4 to listOf(1),
                6 to listOf(1, SECOND_PART),
                21 to listOf(1),
            )
        return index(
            listOf(Tag(3, 1, 0x01), Tag(4, 1, 0x02), Tag(6, 2, 0x04), Tag(21, 1, 0x08)),
            listOf(
                Entry("0", mapOf(3 to listOf(labelAt[0]), 4 to listOf(0), 6 to listOf(0, 0))),
                Entry("1", mapOf(3 to listOf(labelAt[1]), 4 to listOf(0), 6 to listOf(1, 0))),
                Entry("2", second),
            ),
            labels,
        )
    }

    /** [headers] with an EXTH record saying the newer part's headers are at record [boundary]. */
    private fun withBoundary(headers: ByteArray, boundary: Int): ByteArray {
        val exth = 16 + KindleRecords.MOBI_HEADER
        val entry = KindleRecords.u32(121) + KindleRecords.u32(12) + KindleRecords.u32(boundary)
        val grown =
            headers.copyOfRange(0, exth + 12) + entry + headers.copyOfRange(exth + 12, headers.size)
        with(KindleRecords) {
            grown.putU32(exth + 4, headers.u32(exth + 4).toInt() + entry.size)
            grown.putU32(exth + 8, headers.u32(exth + 8).toInt() + 1)
            // The full name moves along with the records before it.
            grown.putU32(84, headers.u32(84).toInt() + entry.size)
        }
        return grown
    }

    private fun firstFragment(): String = FIRST_FRAGMENT.replace("@", base32(SECOND_PART, 10))

    private const val FIRST_SKELETON =
        """<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml">""" +
            """<head><title>One</title><link href="kindle:flow:0001?mime=text/css" """ +
            """rel="stylesheet" type="text/css"/></head><body aid="0"></body></html>"""

    /** The first file's fragment; @ is where its second link points, filled in when it's known. */
    private const val FIRST_FRAGMENT =
        """<h1 aid="1">Chapter One</h1><p aid="2">On to """ +
            """<a href="kindle:pos:fid:0001:off:0000000000">two</a>, or to """ +
            """<a href="kindle:pos:fid:0001:off:@">its second part</a>.""" +
            """<img src="kindle:embed:0001?mime=image/png" alt=""/></p>"""

    private const val SECOND_SKELETON =
        """<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml">""" +
            "<head><title>Two</title></head><body></body></html>"

    private const val SECOND_FRAGMENT =
        """<div id="two"><h1>Chapter Two</h1><p>A picture: """ +
            """<img src="kindle:flow:0002?mime=image/svg+xml" alt=""/></p>""" +
            """<p class="second">The second part, in quotes.</p></div>"""

    private const val STYLES =
        """p { margin: 0 } @font-face { font-family: "Sample"; """ +
            "src: url(kindle:embed:0002?mime=application/x-font-ttf) }"

    private const val SVG =
        """<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" """ +
            """viewBox="0 0 1 1"><image width="1" height="1" """ +
            """xlink:href="kindle:embed:0001?mime=image/png"/></svg>"""
}
