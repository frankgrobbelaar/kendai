package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.books.CR
import io.github.frankgrobbelaar.kendai.books.LF
import io.github.frankgrobbelaar.kendai.books.shownLine
import io.github.frankgrobbelaar.kendai.library.PlainText
import io.github.frankgrobbelaar.kendai.library.readUpTo
import java.io.File
import java.lang.Character.UnicodeScript
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Which [TextEncoding] a guide was likely written in, from a [sample] of its bytes, likeliest
 * first: each reads them, and those that read them without a mistake come first, the one whose text
 * looks most like writing first among them, then in [TextEncoding]'s own order. A UTF-16 byte-order
 * mark puts its UTF-16 first of all, and then a sample that's mostly UTF-8 ([isMostlyUtf8]) puts
 * UTF-8 first, as the guide reader reads it as UTF-8 too.
 */
internal fun rankedEncodings(sample: ByteArray): List<TextEncoding> {
    val start = String(sample, 0, minOf(sample.size, 2), Charsets.ISO_8859_1)
    val marked =
        when (start) {
            UTF16_LE_MARK -> TextEncoding.Utf16Le
            UTF16_BE_MARK -> TextEncoding.Utf16Be
            else -> null
        }
    val mostlyUtf8 = isMostlyUtf8(sample)
    return TextEncoding.entries
        .map { readingOf(sample, it) }
        .sortedWith(
            compareByDescending<Reading> { it.encoding == marked }
                .thenByDescending { mostlyUtf8 && it.encoding == TextEncoding.Utf8 }
                .thenByDescending { it.strict }
                .thenByDescending { it.score }
        )
        .map { it.encoding }
}

private class Reading(val encoding: TextEncoding, val strict: Boolean, val score: Float)

/** How [sample] reads in [encoding]: whether without a mistake, and how much like writing. */
private fun readingOf(sample: ByteArray, encoding: TextEncoding): Reading {
    // Mended UTF-8 reads any bytes, so it's as strict as UTF-8 is.
    val strictCharset = if (encoding == TextEncoding.Utf8) Charsets.UTF_8 else encoding.charset
    val strict = strictly(sample, strictCharset)
    return Reading(encoding, strict != null, scoreOf(strict ?: decoded(sample, encoding.charset)))
}

/**
 * Whether [sample] reads better in [one] than in [other], as [rankedEncodings] ranks them: without
 * a mistake where the other makes one, or else more like writing. A tie is no better.
 */
internal fun readsBetter(sample: ByteArray, one: TextEncoding, other: TextEncoding): Boolean {
    val first = readingOf(sample, one)
    val second = readingOf(sample, other)
    return compareValuesBy(first, second, { it.strict }, { it.score }) > 0
}

/**
 * The part of the guide in [file] that shows how it's written: 64 KB from its first byte beyond
 * ASCII, where encodings read differently, and a few kilobytes before it, for the start of its
 * line; or, if it has none, its start, as ASCII reads the same in every encoding but UTF-16.
 */
internal fun sampleOf(file: File): ByteArray =
    file.inputStream().use { input ->
        val start = input.readUpTo(SAMPLE)
        var before = ByteArray(0)
        var block = start
        // ASCII's bytes are 0 to 127; the rest are negative.
        var first = block.indexOfFirst { it < 0 }
        while (first < 0 && block.isNotEmpty()) {
            before = block
            block = input.readUpTo(SAMPLE)
            first = block.indexOfFirst { it < 0 }
        }
        if (first < 0) {
            start
        } else {
            val read = before + block
            val from = before.size + first
            // And on to a whole sample's worth past the first byte beyond ASCII.
            read.copyOfRange(maxOf(0, from - LEAD), read.size) + input.readUpTo(first)
        }
    }

private const val SAMPLE = 64 * 1024
private const val LEAD = 4 * 1024

/**
 * Whether [sample] is UTF-8 already, as text in another encoding almost never reads as; but not
 * UTF-16, whose nul bytes are UTF-8 too.
 */
internal fun isUtf8(sample: ByteArray): Boolean =
    sample.none { it.toInt() == 0 } && strictly(sample, Charsets.UTF_8) != null

/**
 * Whether [sample] is mostly UTF-8, as the guide reader judges a guide ([PlainText.isMostlyUtf8]),
 * with a letter beyond ASCII at the least to say so: a sample without one, ASCII or UTF-16 that
 * writes ASCII alone, could be in anything.
 */
internal fun isMostlyUtf8(sample: ByteArray): Boolean {
    val text = decoded(sample, Charsets.UTF_8)
    val stray = text.count { it == REPLACEMENT }
    val read = text.count { it >= ASCII_END } - stray
    return read > 0 && PlainText.isMostlyUtf8(read, stray)
}

/**
 * Up to [count] lines of [sample] as [encoding] reads them, and as the reader shows them, from the
 * next few kilobytes: from the line with the first byte beyond ASCII, where encodings read
 * differently, or from the start if there's none, or the sample is UTF-16.
 */
internal fun previewOf(sample: ByteArray, encoding: TextEncoding, count: Int): List<String> {
    var from = sample.indexOfFirst { it < 0 }
    if (encoding.wide || from < 0) from = 0
    while (from > 0 && sample[from - 1] != LF && sample[from - 1] != CR) from--
    val bytes = sample.copyOfRange(from, minOf(sample.size, from + PREVIEW_BYTES))
    val text = decoded(bytes, encoding.charset)
    return text.removePrefix(BYTE_ORDER_MARK).lineSequence().take(count).map(::shownLine).toList()
}

/** [bytes] read with [charset], but for a letter cut off at their end; null if one isn't text. */
internal fun strictly(bytes: ByteArray, charset: Charset): String? =
    decode(bytes, charset, CodingErrorAction.REPORT)

/**
 * [bytes] read with [charset], but for a letter cut off at their end; U+FFFD for what isn't text.
 */
internal fun decoded(bytes: ByteArray, charset: Charset): String =
    checkNotNull(decode(bytes, charset, CodingErrorAction.REPLACE))

private fun decode(bytes: ByteArray, charset: Charset, action: CodingErrorAction): String? {
    val decoder = charset.newDecoder().onMalformedInput(action).onUnmappableCharacter(action)
    val text = CharBuffer.allocate((bytes.size * decoder.maxCharsPerByte()).toInt() + 1)
    val result = decoder.decode(ByteBuffer.wrap(bytes), text, false)
    return if (result.isError) null else text.flip().toString()
}

/**
 * How much [text] looks like writing, up to 1 when all of it does: ASCII; words in one alphabet,
 * Latin or Cyrillic, with capitals where capitals go; kana; the commonest Chinese characters and
 * Hangul; and box drawing beside more of it, as DOS drew. What no writing holds, such as control
 * characters, counts against it.
 */
internal fun scoreOf(text: String): Float {
    if (text.isEmpty()) return 0f
    val capitals = mostlyCapitals(text)
    var sum = 0f
    var at = 0
    while (at < text.length) {
        if (text[at].isWordLetter()) {
            var end = at + 1
            while (end < text.length && text[end].isWordLetter()) end++
            sum += weightOf(text.substring(at, end), capitals)
            at = end
        } else {
            sum += weightAt(text, at)
            at++
        }
    }
    return sum / text.length
}

/**
 * A [word]'s weight, a letter at a time, but a quarter for each if it's [garbled], as no word
 * written in one encoding and read in another reads as writing. Greek, which no encoding here
 * writes words in, is never right.
 */
private fun weightOf(word: String, capitals: Boolean): Float {
    if (garbled(word)) return word.length * UNLIKELY
    var sum = 0f
    for (at in word.indices) sum += weightIn(word, at, capitals)
    return sum
}

/**
 * Whether [word] mixes alphabets, or is Greek, or is accented Latin letters alone, as a Cyrillic
 * word read as Latin letters is and no word of three letters or more written in them is.
 */
private fun garbled(word: String): Boolean {
    val script = UnicodeScript.of(word[0].code)
    val mixed = script == UnicodeScript.GREEK || word.any { UnicodeScript.of(it.code) != script }
    val accentsOnly =
        script == UnicodeScript.LATIN && word.length >= LONG_WORD && word.none { it < ASCII_END }
    return mixed || accentsOnly
}

/**
 * The weight of [word]'s letter [at]. Read in the wrong encoding, a letter beyond ASCII is a
 * capital in a word's middle, or anywhere if [capitals] are most of those letters, or the third of
 * one letter in a row, as DOS's box drawing read as letters is.
 */
private fun weightIn(word: String, at: Int, capitals: Boolean): Float {
    val letter = word[at]
    return when {
        letter < ASCII_END -> 1f
        at >= 2 && letter == word[at - 1] && letter == word[at - 2] -> UNLIKELY
        letter.isUpperCase() && at > 0 && word[at - 1].isLowerCase() -> UNLIKELY
        letter.isUpperCase() && capitals -> DOUBTFUL
        else -> 1f
    }
}

/** The weight of [text]'s letter [at], one not in a word in an alphabet. */
private fun weightAt(text: String, at: Int): Float {
    val letter = text[at]
    return when {
        letter.isWriting() -> 1f
        letter.isNoWriting() -> -1f
        letter in HAN -> commonness(letter in COMMON_HAN)
        letter in HANGUL -> commonness(letter in COMMON_HANGUL)
        letter in HALF_WIDTH_KANA -> halfWidthKanaAt(text, at)
        letter in BOX_DRAWING -> if (text.drawsAt(at - 1) || text.drawsAt(at + 1)) 1f else UNLIKELY
        letter in LATIN_1_SIGNS -> DOUBTFUL
        else -> UNLIKELY
    }
}

/**
 * Whether this is writing wherever it is: ASCII, a line break, kana, CJK punctuation, or one of the
 * [SYMBOLS] Japanese guides draw with.
 */
private fun Char.isWriting(): Boolean =
    this in PRINTABLE ||
        this in BREAKS ||
        this in KANA ||
        this in FULL_WIDTH ||
        this in PUNCTUATION ||
        this in SYMBOLS

/** Whether this is no part of writing: a control character, private use, or what isn't text. */
private fun Char.isNoWriting(): Boolean =
    this < ' ' || this in CONTROLS || this in PRIVATE_USE || this == REPLACEMENT

/** A Chinese character's or a Hangul syllable's weight: full if it's [common], else half. */
private fun commonness(common: Boolean): Float = if (common) 1f else DOUBTFUL

/**
 * The weight of the half-width kana at [at] in [text]: full in a word of them, but not alone, nor
 * the third of one in a row, as DOS's box drawing read in Shift-JIS is, each side of a box alone
 * and its top a line of one kana.
 */
private fun halfWidthKanaAt(text: String, at: Int): Float {
    val inWord = text.halfWidthAt(at - 1) || text.halfWidthAt(at + 1)
    val repeated = at >= 2 && text[at] == text[at - 1] && text[at] == text[at - 2]
    return if (inWord && !repeated) 1f else UNLIKELY
}

private fun String.halfWidthAt(at: Int): Boolean = at in indices && this[at] in HALF_WIDTH_KANA

private fun String.drawsAt(at: Int): Boolean = at in indices && this[at] in BOX_DRAWING

/** Whether capitals are most of [text]'s letters beyond ASCII, in words in an alphabet. */
private fun mostlyCapitals(text: String): Boolean {
    var capitals = 0
    var small = 0
    for (letter in text) {
        if (letter < ASCII_END || !letter.isWordLetter()) continue
        if (letter.isUpperCase()) capitals++ else if (letter.isLowerCase()) small++
    }
    return capitals > small
}

/** Whether this is a letter of an alphabet: Latin, Cyrillic or Greek. */
private fun Char.isWordLetter(): Boolean = isLetter() && UnicodeScript.of(code) in ALPHABETS

private val ALPHABETS = setOf(UnicodeScript.LATIN, UnicodeScript.CYRILLIC, UnicodeScript.GREEK)

/** How much a letter that's unlikely in writing counts, and one that's possible but uncommon. */
private const val UNLIKELY = 0.25f
private const val DOUBTFUL = 0.5f
private const val LONG_WORD = 3
private const val PREVIEW_BYTES = 8 * 1024

private const val ASCII_END = '\u0080'
private const val REPLACEMENT = '\uFFFD'
private const val BYTE_ORDER_MARK = "\uFEFF"
/** UTF-16's byte-order marks, as ISO 8859-1 reads their two bytes. */
private const val UTF16_LE_MARK = "\u00FF\u00FE"
private const val UTF16_BE_MARK = "\u00FE\u00FF"
private const val BREAKS = "\t\n\u000C\r"
private val PRINTABLE = ' '..'~'
private val CONTROLS = '\u007F'..'\u009F'
private val PRIVATE_USE = '\uE000'..'\uF8FF'

/** Chinese and Japanese punctuation, hiragana and katakana. */
private val KANA = '\u3000'..'\u30FF'

/** ASCII's letters, digits and punctuation as wide as a Chinese character. */
private val FULL_WIDTH = '\uFF01'..'\uFF5E'

/** Katakana and Japanese punctuation half as wide, as Shift-JIS writes them in a byte each. */
private val HALF_WIDTH_KANA = '\uFF61'..'\uFF9F'

/** The marks, arrows and shapes Japanese guides draw with, and the times sign. */
private const val SYMBOLS = "※←↑→↓●○◆◇□■▲△▼▽★☆♪×"

/** Dashes, quotation marks, bullets and the ellipsis. */
private val PUNCTUATION = '\u2010'..'\u2027'
private val HAN = '\u4E00'..'\u9FFF'
private val HANGUL = '\uAC00'..'\uD7A3'

/** Box drawing, shades and blocks, and the square DOS drew with. */
private val BOX_DRAWING = '\u2500'..'\u25A0'

/** Latin-1's signs and punctuation, from the no-break space to the inverted question mark. */
private val LATIN_1_SIGNS = '\u00A0'..'\u00BF'

/**
 * Chinese characters common in writing, simplified and traditional, and in Japanese, game guides'
 * words among them: the rest count for less, as text read in the wrong encoding is mostly those.
 */
private val COMMON_HAN =
    ("的一是不了人我在有他这中大来上国个到说们为子和你地出道也时年得就那要下以生会自着去之过家学" +
            "对可她里后小么心多天而能好都然没日于起还发成事只作当想看文无开手十用主行方又如前所本见经头" +
            "面公同三已老从动两长知民样现分将外但身些与高意进把法此实回二理美点月明其种声全工己话儿者向" +
            "情部正名定女问力机给等几很业最间新什打便位因重被走电四第门相次东政海口使教西再平真听世气信" +
            "北少关并内加化由却代军产入先山五太水万市眼体别处总才场师书比住员九笑性通目华报立马命张活难" +
            "神数件安表原车白应路期叫死常提感金何更反合放做系计或司利受光王果亲界及今京务制解各任至清物" +
            "台象记边共风战干接它许八特觉望直服毛林题建南度统色字请交爱让认算论百吃义科怎元社术结六功指" +
            "思非流每青管夫连远资队跟带花快条院变联言权往展该领传近留红治决周保达办运武半候七必城父强步" +
            "完革深区即求品士转量空甚众技轻程告江语英基派满式李息写呢识极令黄德收脸钱党倒未持取设始版双" +
            "历越史商千片容研像找友孩站广改议形委早房音火际则首单据导影失拿网香似斯专石若兵弟谁校读志飞" +
            "观争究包组造落视济喜离虽坐集编宝谈府拉黑且随格尽剑讲布杀微怕母调局根曾准团段终乐切级克精哪" +
            "官示冷域孙拍這個們來為國說時對經會後過還發見現開當動與長實點樣學關問題麼裡讓親電話書記應氣" +
            "聽頭從東車門種號將進聲歲業機給錢讀難義寫愛邊間無務際該變觀戰隊遊戲攻略寶箱燈籠檔館沉沒気私" +
            "彼達様聞食飲買売歩休終待古短暗弱遅遠広狭軽細選択画説右左押装備魔撃防御復敵味仲闘術験値宿屋" +
            "具店器鍵扉階町村洞窟塔章稼雷氷沈庫灯游戏敌备图隐藏验斗角剧选择获击败裝圖隱級驗鬥劇擇獲擊敗")
        .toHashSet()

/** Hangul's commonest syllables, as [COMMON_HAN] has Chinese characters. */
private val COMMON_HANGUL =
    ("이의다는에을하고가지로서한기도사어자리대를인일라아수나시들것있그거니해정보요제주상게면전부" +
            "성비우내만구데공소장중여동무위적과람때문년말생국원화경계신연개습었았했되된될할합함입없같또" +
            "더잘못안왜좀많모든두세네오저너및으와까터께처럼마며쪽북남켜불등앉은록관략드임체력격방법템스" +
            "던퀘트레벨험치획득갑옷열쇠층탑굴몬킬")
        .toHashSet()
