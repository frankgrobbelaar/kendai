package io.github.frankgrobbelaar.kendai.convert

import java.nio.charset.Charset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guessing the encoding a guide was written in, and previewing it as each reads it. */
class EncodingGuessTest {
    @Test
    fun `the encoding a guide was written in comes first`() {
        val guides =
            listOf(
                JAPANESE to "windows-31j",
                JAPANESE to "EUC-JP",
                DOS to "IBM437",
                FRENCH to "windows-1252",
                POLISH to "windows-1250",
                // Its letters are letters in Windows-1252 too, but for its ť.
                CZECH to "windows-1250",
                RUSSIAN to "windows-1251",
                RUSSIAN to "KOI8-R",
                SIMPLIFIED to "GB18030",
                TRADITIONAL to "x-windows-950",
                KOREAN to "x-windows-949",
                ENGLISH to "UTF-16LE",
                ENGLISH to "UTF-16BE",
                // Behind a heading in English, as many guides start.
                "Final Fantasy walkthrough, version 1.2\n$RUSSIAN" to "windows-1251",
                "Final Fantasy walkthrough, version 1.2\n$JAPANESE" to "windows-31j",
                HALF_WIDTH to "windows-31j",
                // Not DOS's, as its signs and leaders of middle dots read in it as letters and
                // corners, nor Windows-1250's, as its pound reads in it as "Ł".
                SHOP to "windows-1252",
                GERMAN to "IBM437",
                SPANISH to "IBM437",
            )
        val expected =
            listOf(
                TextEncoding.ShiftJis,
                TextEncoding.EucJp,
                TextEncoding.Dos,
                TextEncoding.Windows1252,
                TextEncoding.Windows1250,
                TextEncoding.Windows1250,
                TextEncoding.Windows1251,
                TextEncoding.Koi8R,
                TextEncoding.Gb18030,
                TextEncoding.Big5,
                TextEncoding.EucKr,
                TextEncoding.Utf16Le,
                TextEncoding.Utf16Be,
                TextEncoding.Windows1251,
                TextEncoding.ShiftJis,
                TextEncoding.ShiftJis,
                TextEncoding.Windows1252,
                TextEncoding.Dos,
                TextEncoding.Dos,
            )

        for ((guide, writtenIn) in guides.zip(expected)) {
            val (text, charset) = guide
            val ranked = rankedEncodings(text.toByteArray(Charset.forName(charset)))
            assertEquals("$charset: $ranked", writtenIn, ranked.first())
            assertEquals(TextEncoding.entries.toSet(), ranked.toSet())
        }
    }

    @Test
    fun `a guide is DOS's if it has what only DOS's writes, and reads better so`() {
        val dos = charset("IBM437")
        val windows = charset("windows-1252")

        // Three or more of its drawing bytes in a row.
        assertTrue(readsAsDos("╔═══╗ Items ────────".toByteArray(dos)))
        assertTrue(readsAsDos("Go north, then ░▒▓".toByteArray(dos)))
        // A letter Windows-1252 has none for, or one of "áíóúñ" between ASCII's letters.
        assertTrue(readsAsDos(GERMAN.toByteArray(dos)))
        assertTrue(readsAsDos(SPANISH.toByteArray(dos)))
        // Two drawing bytes in a row are accented capitals as often, as "ÉÈ" is.
        assertFalse(readsAsDos("╔╗ ╚╝".toByteArray(dos)))
        assertFalse(readsAsDos(SHOP.toByteArray(windows)))
        assertFalse(readsAsDos(FRENCH.toByteArray(windows)))
    }

    @Test
    fun `no-break spaces, leaders and arrows are Windows-1252's, not DOS's letters or half-width kana`() {
        val windows = charset("windows-1252")
        // DOS's á is Windows-1252's no-break space, its corners "»" and "«", and Shift-JIS reads
        // middle dots and arrows as half-width kana alone, "ｷｷｷ".
        for (guide in listOf(NO_BREAK, LEADERS, ARROWS, ARROW, DEGREES)) {
            val sample = guide.toByteArray(windows)

            assertFalse(guide, readsAsDos(sample))
            assertEquals(guide, TextEncoding.Windows1252, rankedEncodings(sample).first())
        }
    }

    @Test
    fun `ties go to UTF-8, Windows-1252 and DOS's, as most guides are written in them`() {
        // A price in pounds, which KOI8-R reads as "ё39.99", and French and Spanish, whose accents
        // and opening marks Windows-1250 reads as letters, "COMPLČTE" and "żDónde".
        for (guide in listOf(POUNDS, FRENCH_HEADING, SPANISH_QUESTION)) {
            val ranked = rankedEncodings(guide.toByteArray(charset("windows-1252")))

            assertEquals(guide, TextEncoding.Windows1252, ranked.first())
        }
        // So Czech whose letters are all Windows-1252's too comes second for it.
        val czech = rankedEncodings(LATIN_CZECH.toByteArray(charset("windows-1250")))
        assertEquals(listOf(TextEncoding.Windows1252, TextEncoding.Windows1250), czech.take(2))
    }

    @Test
    fun `a UTF-16 byte-order mark puts its UTF-16 first`() {
        val marked = byteArrayOf(-2, -1) + ENGLISH.toByteArray(Charsets.UTF_16BE)

        assertEquals(TextEncoding.Utf16Be, rankedEncodings(marked).first())
        assertEquals(TextEncoding.Utf16Le, rankedEncodings(byteArrayOf(-1, -2)).first())
    }

    @Test
    fun `a guide mostly in UTF-8 is read as UTF-8 first, its stray bytes as Windows-1252 reads them`() {
        // A quote pasted from Windows, and a nul byte, which the reader reads past.
        val mixed =
            "Le château est à l'ouest. C".toByteArray() +
                byteArrayOf(-110) +
                "est très loin, près du lac.\u0000".toByteArray()

        assertFalse(isUtf8(mixed))
        assertTrue(isMostlyUtf8(mixed))
        val ranked = rankedEncodings(mixed)
        assertEquals(TextEncoding.Utf8, ranked.first())
        assertEquals(
            // The preview leaves the nul out, as the reader does.
            listOf("Le château est à l'ouest. C’est très loin, près du lac."),
            previewOf(mixed, ranked.first(), 1),
        )
        // Nothing beyond ASCII says nothing: it's UTF-16's, here.
        assertFalse(isMostlyUtf8(ENGLISH.toByteArray(Charsets.UTF_16LE)))
        val windows = FRENCH.toByteArray(Charset.forName("windows-1252"))
        assertFalse(isMostlyUtf8(windows))
        assertEquals(TextEncoding.Windows1252, rankedEncodings(windows).first())
    }

    @Test
    fun `a guide in UTF-8 already, or in ASCII, is UTF-8, and UTF-16 isn't`() {
        assertTrue(isUtf8(JAPANESE.toByteArray()))
        assertTrue(isUtf8(ENGLISH.toByteArray()))
        assertFalse(isUtf8(JAPANESE.toByteArray(Charset.forName("windows-31j"))))
        assertFalse(isUtf8(ENGLISH.toByteArray(Charsets.UTF_16LE)))
    }

    @Test
    fun `the preview starts at the first line encodings read differently`() {
        val guide = (ENGLISH_GUIDE + RUSSIAN).toByteArray(Charset.forName("KOI8-R"))

        assertEquals(
            listOf("Привет, мир! Это руководство по игре. Идите на север, затем возьмите ключ."),
            previewOf(guide, TextEncoding.Koi8R, 1),
        )
        assertEquals(
            listOf("Starfall Tactics", "        by Mika"),
            previewOf(ENGLISH_GUIDE.toByteArray(), TextEncoding.Windows1252, 2),
        )
    }

    @Test
    fun `a UTF-16 guide's preview starts at its start, without its byte-order mark`() {
        val guide = byteArrayOf(-1, -2) + ENGLISH.toByteArray(Charsets.UTF_16LE)

        assertEquals(
            listOf("Starfall Tactics walkthrough", "Go north past the lantern posts."),
            previewOf(guide, TextEncoding.Utf16Le, 2),
        )
    }

    @Test
    fun `a letter cut off at the end of the bytes read is left out, not a mistake`() {
        val cut = JAPANESE.toByteArray(Charset.forName("windows-31j")).copyOf(3)
        val shiftJis = TextEncoding.ShiftJis.charset

        assertEquals("ゲ", strictly(cut, shiftJis))
        assertEquals("ゲ", decoded(cut, shiftJis))
        assertNull(strictly(byteArrayOf(-128), Charsets.UTF_8))
        assertEquals("\uFFFD", decoded(byteArrayOf(-128, 0x20), Charsets.UTF_8).take(1))
    }

    @Test
    fun `kendai's own code page 437 reads every byte as Java's does`() {
        val bytes = ByteArray(256) { it.toByte() }

        assertEquals(String(bytes, Charset.forName("IBM437")), decoded(bytes, DosCharset))
        assertEquals(128, DosCharset.upperHalf.length)
    }

    @Test
    fun `kendai's own Windows-1252 reads every byte as Android's does`() {
        val bytes = ByteArray(256) { it.toByte() }
        val java = String(bytes, Charset.forName("windows-1252"))
        val read = decoded(bytes, Windows1252Charset)

        // Java's has no letter for five of its bytes, which Android's reads as control characters.
        val none = listOf(0x81, 0x8D, 0x8F, 0x90, 0x9D)
        assertEquals(none, java.indices.filter { java[it] == '\uFFFD' })
        for (byte in bytes.indices) {
            assertEquals(if (byte in none) byte.toChar() else java[byte], read[byte])
        }
        assertEquals(128, Windows1252Charset.upperHalf.length)
    }

    @Test
    fun `a Windows-1250 guide with a letter Windows-1252 has none for isn't DOS's, as on a phone`() {
        // Their ť and Ź are bytes code page 437 writes ¥ and Å with, which Windows-1252 reads as
        // control characters.
        for (guide in listOf(SLOVAK, POLISH_HEADING)) {
            assertFalse(guide, readsAsDos(guide.toByteArray(charset("windows-1250"))))
        }
    }

    private companion object {
        val JAPANESE =
            unixLines(
                "ゲームの攻略ガイドです。第三章：沈んだ書庫",
                "北へ進み、灯籠に火をつけよう。宝箱の中に鍵がある。",
                "ボスは弱点の雷魔法で倒せる。経験値を稼いでから進もう。",
            )
        val RUSSIAN =
            unixLines(
                "Привет, мир! Это руководство по игре. Идите на север, затем возьмите ключ.",
                "Босс слаб к огню.",
            )
        val DOS =
            unixLines(
                "╔══════════════╗",
                "║  WALKTHROUGH ║",
                "╚══════════════╝",
                "Go north, then ░░▒▒▓▓ the boss.",
            )
        // Its accents are letters in Windows-1250 too, which comes first among ties, but not its
        // signs.
        val FRENCH =
            unixLines(
                "Le château est à l'ouest. Prenez la clé, très vite. Größe über alles.",
                "¡Señor niño! Niveau ½, x².",
            )
        val POLISH =
            unixLines("Zażółć gęślą jaźń. Příliš žluťoučký kůň úpěl ďábelské ódy. Idź na północ.")
        val CZECH = unixLines("Kůň úpěl ďábelské ódy. Ať jdete kamkoli, otevřete truhlu.")
        val LATIN_CZECH = unixLines("Kůň úpěl ďábelské ódy. Jděte na sever a otevřete truhlu.")
        val SLOVAK =
            unixLines(
                "Na začiatku hry sa ocitneš v malej dedine. V jaskyni ťa čakajú goblini a truhlica",
                "s liečivým elixírom. Musíš ju otvoriť kľúčom, ktorý nájdeš pri studni.",
            )
        val POLISH_HEADING =
            unixLines(
                "ŹRÓDŁO MOCY",
                "Źródło znajduje się za wodospadem. Na początku gry znajdziesz się w małej wiosce.",
            )
        val SHOP =
            windowsLines(
                "Copyright © 2004 by Ranger",
                "Elixir ........ £29.99",
                "Potion ········ 50",
                "Ether  ········ 150",
            )
        // Pasted from a web page, and drawn with leaders and arrows.
        val NO_BREAK = windowsLines("Final\u00A0Fantasy\u00A0VII walkthrough", "Press\u00A0Start.")
        val LEADERS = windowsLines("Potion ··· 50", "Ether ··· 150", "Elixir ··· 900")
        val ARROWS = windowsLines("»»» CHAPTER 1 «««", "Go north to the cave.", "»» CHAPTER 2 ««")
        val ARROW = windowsLines("» Go north to the cave.", "» Talk to the elder.")
        val DEGREES = windowsLines("Turn 90° left, then 180° around.", "It is 30°C in the desert.")
        val POUNDS = windowsLines("The Collector's Edition costs £39.99, the guide £12.50.")
        val FRENCH_HEADING = windowsLines("SOLUTION COMPLÈTE", "Chapitre 1 : Le début")
        val SPANISH_QUESTION = windowsLines("¿Dónde está la llave? ¡Cuidado! Español.")
        val GERMAN = unixLines("Lösungsweg für Zelda. Drücke die Taste.")
        val SPANISH = unixLines("Guía en Español. Pulse el botón para continuar.")
        val HALF_WIDTH = unixLines("ｱｲﾃﾑ: ﾎﾟｰｼｮﾝ x3", "※ ｷﾀﾍ ｽｽﾑ → ﾎﾞｽ ★")
        val SIMPLIFIED = unixLines("这是游戏的攻略指南。第三章：沉没的档案馆。向北走，点亮所有的灯笼，然后打开宝箱。")
        val TRADITIONAL = unixLines("這是遊戲的攻略指南。第三章：沉沒的檔案館。向北走，點亮所有的燈籠，然後打開寶箱。")
        val KOREAN = unixLines("이것은 게임 공략 가이드입니다. 제3장: 가라앉은 기록 보관소. 북쪽으로 가서 모든 등불을 켜세요.")
        val ENGLISH =
            windowsLines("Starfall Tactics walkthrough", "Go north past the lantern posts.")
        val ENGLISH_GUIDE = windowsLines("Starfall Tactics", "\tby Mika")
    }
}
