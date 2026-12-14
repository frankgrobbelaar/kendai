package io.github.frankgrobbelaar.kendai.recognition

import io.github.frankgrobbelaar.kendai.convert.ConvertException
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class LanguagesTest {
    @get:Rule val temporary = TemporaryFolder()

    private val folder by lazy { temporary.newFolder("tesseract") }

    /** A model as GitHub would send it, its pin made from these bytes. */
    private val model = ByteArray(100_000) { (it * 31 % 251).toByte() }
    private val english = pinOf("eng", model)
    private val german = pinOf("deu", "ein anderes Modell".toByteArray())

    /** What GitHub sends for each model, by its address. */
    private val served = mutableMapOf(urlOf(english) to model)
    private val asked = mutableListOf<String>()

    private fun get(url: String): InputStream {
        asked += url
        return served[url]?.inputStream() ?: throw IOException("HTTP 404 from $url")
    }

    private fun TestScope.languages(get: (String) -> InputStream = ::get): Languages {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        return Languages(
            folder = folder,
            scope = CoroutineScope(SupervisorJob() + dispatcher),
            offered = listOf(english, german),
            get = get,
            io = dispatcher,
        )
    }

    private val Languages.now: Map<String, LanguageState>
        get() = states.value!!

    private fun modelOf(language: Language) = File(folder, "tessdata/${language.code}.traineddata")

    @Test
    fun `nothing is installed, or asked of GitHub, until a language is downloaded`() = runTest {
        val languages = languages()

        assertEquals(LanguageState.Available, languages.now["eng"])
        assertEquals(LanguageState.Available, languages.now["deu"])
        assertTrue(languages.installed().isEmpty())
        assertTrue(asked.isEmpty())
    }

    @Test
    fun `a language downloaded is checked and kept where Tesseract reads it`() = runTest {
        val languages = languages()

        languages.download("eng")

        assertEquals(LanguageState.Installed, languages.now["eng"])
        assertArrayEquals(model, modelOf(english).readBytes())
        assertEquals(listOf(english), languages.installed())
        // Only from tessdata_fast, at the commit pinned.
        assertEquals(
            listOf(
                "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/" +
                    "${Languages.COMMIT}/eng.traineddata"
            ),
            asked,
        )
        assertEquals(listOf("tessdata"), folder.list()?.filter { it != "downloads" })
        assertTrue(File(folder, "downloads").list().isNullOrEmpty())
    }

    @Test
    fun `a download that isn't the model pinned is refused and deleted`() = runTest {
        // As many bytes as the pin says, but not the ones it says.
        served[urlOf(english)] = model.copyOf().also { it[1000] = (it[1000] + 1).toByte() }
        val languages = languages()

        languages.download("eng")

        assertEquals(LanguageState.Failed, languages.now["eng"])
        assertFalse(modelOf(english).exists())
        assertTrue(File(folder, "downloads").list().isNullOrEmpty())
        assertTrue(languages.installed().isEmpty())
    }

    @Test
    fun `a download bigger than its pin is refused, without reading the rest`() = runTest {
        var read = 0
        val endless =
            object : InputStream() {
                override fun read(): Int = 0.also { read++ }

                override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                    read += length
                    return length
                }
            }
        val languages = languages(get = { endless })

        languages.download("eng")

        assertEquals(LanguageState.Failed, languages.now["eng"])
        assertFalse(modelOf(english).exists())
        assertTrue(File(folder, "downloads").list().isNullOrEmpty())
        assertTrue(read < model.size * 2)
    }

    @Test
    fun `a download cut short is refused and deleted`() = runTest {
        served[urlOf(english)] = model.copyOf(model.size / 2)
        val languages = languages()

        languages.download("eng")

        assertEquals(LanguageState.Failed, languages.now["eng"])
        assertFalse(modelOf(english).exists())
    }

    @Test
    fun `a download that fails can be tried again`() = runTest {
        served.remove(urlOf(english))
        val languages = languages()
        languages.download("eng")
        assertEquals(LanguageState.Failed, languages.now["eng"])

        served[urlOf(english)] = model
        languages.download("eng")

        assertEquals(LanguageState.Installed, languages.now["eng"])
    }

    @Test
    fun `a download says how far it's got, and a cancelled one leaves nothing behind`() =
        runBlocking {
            val stalled = CountDownLatch(1)
            val reads = AtomicInteger()
            // Half the model, in less than one read, then nothing more until the test lets it go.
            val slow =
                object : InputStream() {
                    private val bytes = model.inputStream()

                    override fun read(): Int = throw UnsupportedOperationException()

                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                        if (reads.incrementAndGet() > 1) stalled.await()
                        return bytes.read(buffer, offset, minOf(length, model.size / 2))
                    }
                }
            val languages =
                Languages(
                    folder = folder,
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
                    offered = listOf(english, german),
                    get = { slow },
                )
            languages.states.filterNotNull().first()

            languages.download("eng")
            val halfway =
                withTimeout(TIMEOUT) {
                    languages.states.filterNotNull().first {
                        (it["eng"] as? LanguageState.Downloading)?.bytesDone == model.size / 2L
                    }
                }
            assertEquals(LanguageState.Downloading(model.size / 2L), halfway["eng"])
            withTimeout(TIMEOUT) { while (reads.get() < 2) yield() }
            languages.cancel("eng")
            assertEquals(LanguageState.Available, languages.states.value!!["eng"])

            stalled.countDown()
            withTimeout(TIMEOUT) {
                while (!File(folder, "downloads").list().isNullOrEmpty()) yield()
            }
            assertEquals(LanguageState.Available, languages.states.value!!["eng"])
            assertFalse(modelOf(english).exists())
        }

    @Test
    fun `a Cancel too late to stop a download, its model in place, leaves it installed`() =
        runBlocking {
            val tooLate = AtomicBoolean()
            val cancelled = CompletableDeferred<Unit>()
            lateinit var languages: Languages
            // Where the download comes back to from reading and keeping the model: Cancel is
            // pressed as it does, once the model's in its place.
            val back =
                object : CoroutineDispatcher() {
                    override fun dispatch(context: CoroutineContext, block: Runnable) {
                        if (modelOf(english).exists() && tooLate.compareAndSet(false, true)) {
                            languages.cancel("eng")
                            cancelled.complete(Unit)
                        }
                        Dispatchers.Default.dispatch(context, block)
                    }
                }
            languages =
                Languages(
                    folder = folder,
                    scope = CoroutineScope(SupervisorJob() + back),
                    offered = listOf(english, german),
                    get = ::get,
                    io = Dispatchers.IO,
                )
            languages.states.filterNotNull().first()

            languages.download("eng")
            withTimeout(TIMEOUT) { cancelled.await() }

            assertEquals(LanguageState.Installed, languages.states.value!!["eng"])
            assertArrayEquals(model, modelOf(english).readBytes())
        }

    @Test
    fun `a language removed can be downloaded again`() = runTest {
        val languages = languages()
        languages.download("eng")

        languages.remove("eng")

        assertEquals(LanguageState.Available, languages.now["eng"])
        assertFalse(modelOf(english).exists())
        languages.download("eng")
        assertEquals(LanguageState.Installed, languages.now["eng"])
    }

    @Test
    fun `models kept from before are found, and anything else is cleared away`() = runTest {
        File(folder, "tessdata").mkdirs()
        modelOf(english).writeBytes(model)
        // A model that isn't the size pinned, and one not offered.
        modelOf(german).writeBytes(ByteArray(3))
        File(folder, "tessdata/fra.traineddata").writeBytes(ByteArray(3))
        // A download stopped partway as kendai closed.
        File(folder, "downloads").mkdirs()
        File(folder, "downloads/deu.1.part").writeBytes(ByteArray(3))

        val languages = languages()

        assertEquals(LanguageState.Installed, languages.now["eng"])
        assertEquals(LanguageState.Available, languages.now["deu"])
        assertEquals(listOf("eng.traineddata"), File(folder, "tessdata").list()?.toList())
        assertFalse(File(folder, "downloads").exists())
    }

    @Test
    fun `models are checked as Tesseract's about to read them, and one not there is missed`() =
        runTest {
            val languages = languages()
            languages.download("eng")

            languages.check(listOf("eng"))

            assertEquals(LanguageState.Installed, languages.now["eng"])
            assertArrayEquals(model, modelOf(english).readBytes())
            // German isn't downloaded, French isn't offered, and Tesseract needs one at least.
            for (codes in listOf(listOf("eng", "deu"), listOf("fra"), emptyList())) {
                val missed = assertThrows(ConvertException::class.java) { languages.check(codes) }
                assertEquals(ConvertFailure.NoLanguage, missed.why)
            }
        }

    @Test
    fun `a model damaged since it was downloaded is removed, to be downloaded again`() = runTest {
        File(folder, "tessdata").mkdirs()
        // The size pinned, which is all that's checked as kendai starts, but not the bytes.
        modelOf(english).writeBytes(model.copyOf().also { it[1000] = (it[1000] + 1).toByte() })
        val languages = languages()
        assertEquals(LanguageState.Installed, languages.now["eng"])

        val damaged = assertThrows(ConvertException::class.java) { languages.check(listOf("eng")) }

        assertEquals(ConvertFailure.NoLanguage, damaged.why)
        assertFalse(modelOf(english).exists())
        assertEquals(LanguageState.Available, languages.now["eng"])
        languages.download("eng")
        assertEquals(LanguageState.Installed, languages.now["eng"])
    }

    @Test
    fun `each language offered is pinned once, with a size and a SHA-256`() {
        assertEquals(OFFERED.size, OFFERED.map { it.code }.toSet().size)
        for (language in OFFERED) {
            assertTrue(language.code, language.size > 0)
            assertTrue(language.code, Regex("[0-9a-f]{64}").matches(language.sha256))
        }
        assertEquals(40, Languages.COMMIT.length)
        val codes = OFFERED.map { it.code }
        // English, the major European languages, and Japanese, Chinese and Korean.
        for (code in listOf("eng", "deu", "fra", "spa", "ita", "jpn", "chi_sim", "kor")) {
            assertTrue(code, code in codes)
        }
    }

    @Test
    fun `the language offered first is the device's own, if it's offered, or English`() {
        val suggested = { tag: String -> Languages.suggestedFor(Locale.forLanguageTag(tag)).code }
        assertEquals("deu", suggested("de-DE"))
        assertEquals("afr", suggested("af-ZA"))
        assertEquals("nor", suggested("nb-NO"))
        assertEquals("chi_sim", suggested("zh-CN"))
        assertEquals("chi_tra", suggested("zh-TW"))
        assertEquals("chi_tra", suggested("zh-Hant-HK"))
        assertEquals("eng", suggested("en-ZA"))
        assertEquals("eng", suggested("zu-ZA"))
    }

    private companion object {
        const val TIMEOUT = 5_000L

        fun pinOf(code: String, bytes: ByteArray) =
            Language(
                code = code,
                name = code,
                ownName = code,
                size = bytes.size.toLong(),
                sha256 =
                    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
                        "%02x".format(it)
                    },
            )

        fun urlOf(language: Language) = Languages.urlOf(language)
    }
}
