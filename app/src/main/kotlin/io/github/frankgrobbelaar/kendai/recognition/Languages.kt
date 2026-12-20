package io.github.frankgrobbelaar.kendai.recognition

import io.github.frankgrobbelaar.kendai.convert.ConvertException
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.httpGet
import io.github.frankgrobbelaar.kendai.recognition.TesseractRecogniser.Companion.MODEL
import io.github.frankgrobbelaar.kendai.recognition.TesseractRecogniser.Companion.TESSDATA
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.MissingResourceException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A language Clean up can read text in: Tesseract's [code] for it, its [name] in English and its
 * [ownName] in itself, and its model's [size] in bytes and [sha256], as tessdata_fast has it at the
 * commit kendai trusts.
 */
data class Language(
    val code: String,
    val name: String,
    val ownName: String,
    val size: Long,
    val sha256: String,
) {
    /**
     * The language's tag, as a locale has it, with Chinese's script: what its [ownName] is drawn
     * with, as Chinese, Japanese and Korean draw some of the same characters differently.
     */
    val tag: String
        get() =
            when (code) {
                "chi_sim" -> "zh-Hans"
                "chi_tra" -> "zh-Hant"
                else -> TWO_LETTER[code] ?: code
            }
}

/** The languages' two-letter codes by their three-letter ones, which Tesseract's are. */
private val TWO_LETTER by lazy {
    Locale.getISOLanguages().associateBy { Locale.forLanguageTag(it).isO3Language }
}

/** Where a language stands on this device. */
sealed interface LanguageState {
    data object Available : LanguageState

    data class Downloading(val bytesDone: Long = 0) : LanguageState

    data object Installed : LanguageState

    /** Its download failed, or wasn't the file it should be, and was thrown away. */
    data object Failed : LanguageState
}

/** The [offered] languages that are installed, as these [states] say, in the order offered. */
fun installedOf(offered: List<Language>, states: Map<String, LanguageState>): List<Language> =
    offered.filter {
        states[it.code] == LanguageState.Installed
    }

/**
 * The languages Clean up reads text in, Tesseract's models from its tessdata_fast repository on
 * GitHub: each downloaded only when asked, from the [offered] list, which pins it to one commit
 * with its size and SHA-256. A download is checked against both before it's kept, and a model again
 * before Tesseract reads it, so Tesseract, which reads its models in native code, never reads a
 * file that isn't the one pinned. Models are kept in [folder]'s tessdata folder, where Tesseract
 * reads them, until they're removed. Downloads run in [scope], so they go on when the screen that
 * asked goes, and each can be cancelled.
 */
class Languages(
    /** Where Tesseract reads the models from: they're in its tessdata folder. */
    val folder: File,
    private val scope: CoroutineScope,
    val offered: List<Language> = OFFERED,
    private val get: (url: String) -> InputStream = { httpGet(it, "kendai-languages") },
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val state = MutableStateFlow<Map<String, LanguageState>?>(null)
    private val downloads = ConcurrentHashMap<String, Job>()

    /** How many downloads have started, so one cancelled and tried again has a file of its own. */
    private val tries = AtomicInteger()

    /**
     * Each offered language's state, by its code, once the models kept are found; null till then.
     */
    val states: StateFlow<Map<String, LanguageState>?> = state.asStateFlow()

    init {
        scope.launch { state.value = withContext(io) { found() } }
    }

    /** The languages installed, in the order offered, once the models kept are found. */
    suspend fun installed(): List<Language> = installedOf(offered, states.filterNotNull().first())

    /**
     * The models kept from before, each the size it should be; anything else, such as a download
     * stopped partway or a model no longer offered, is cleared away.
     */
    private fun found(): Map<String, LanguageState> {
        File(folder, DOWNLOADS).deleteRecursively()
        val models = File(folder, TESSDATA)
        val sizes = offered.associate { it.code + MODEL to it.size }
        models.listFiles()?.forEach { file ->
            if (sizes[file.name] != file.length()) file.deleteRecursively()
        }
        return offered.associate { language ->
            val kept = modelOf(language.code).isFile
            language.code to if (kept) LanguageState.Installed else LanguageState.Available
        }
    }

    /** Downloads the language with [code], unless it's on its way or installed already. */
    @Synchronized
    fun download(code: String) {
        val language = offered.find { it.code == code } ?: return
        when (state.value?.get(code)) {
            null,
            is LanguageState.Downloading,
            LanguageState.Installed -> return
            else -> set(code, LanguageState.Downloading())
        }
        val attempt = tries.incrementAndGet()
        val downloading =
            scope.launch(start = CoroutineStart.LAZY) {
                try {
                    fetch(language, attempt)
                } catch (_: IOException) {
                    state.update { now ->
                        if (now?.get(code) is LanguageState.Downloading) {
                            now.with(code, LanguageState.Failed)
                        } else now
                    }
                }
                downloads.remove(code, currentCoroutineContext().job)
            }
        downloads[code] = downloading
        downloading.start()
    }

    /** Stops the language with [code] downloading, and throws away what it had. */
    @Synchronized
    fun cancel(code: String) {
        downloads.remove(code)?.cancel()
        state.update { now ->
            if (now?.get(code) is LanguageState.Downloading) now.with(code, LanguageState.Available)
            else now
        }
    }

    /** Removes the language with [code]'s model, which can be downloaded again. */
    fun remove(code: String) {
        if (state.value?.get(code) != LanguageState.Installed) return
        scope.launch {
            withContext(io) { modelOf(code).delete() }
            set(code, LanguageState.Available)
        }
    }

    /**
     * Checks the models of the languages with [codes] are there and still the ones pinned, read
     * through for their SHA-256, as Tesseract is about to read them in native code: one changed
     * since it was downloaded, damaged on the disk, is removed, to be downloaded again. A
     * [ConvertException] says there's no language if one isn't there, or was damaged.
     */
    fun check(codes: List<String>) {
        if (codes.isEmpty() || !codes.all(::intact)) {
            throw ConvertException(ConvertFailure.NoLanguage)
        }
    }

    /**
     * Whether the language with [code] is offered and its model is there and still the one pinned;
     * one that's changed is removed.
     */
    private fun intact(code: String): Boolean {
        val language = offered.find { it.code == code } ?: return false
        val model = modelOf(code)
        if (!model.isFile) return false
        if (sha256Of(model) == language.sha256) return true
        model.delete()
        set(code, LanguageState.Available)
        return false
    }

    /** Where the model of the language with [code] is kept, for Tesseract to read. */
    private fun modelOf(code: String) = File(File(folder, TESSDATA), code + MODEL)

    private fun set(code: String, to: LanguageState) = state.update { it.with(code, to) }

    /**
     * Downloads [language]'s model beside the others, checks it's the size and SHA-256 its pin
     * says, and only then gives it its place, where Tesseract reads it, and says it's installed, as
     * the [attempt]th download. Whatever stops it before that, what it had is thrown away.
     */
    private suspend fun fetch(language: Language, attempt: Int) =
        withContext(io) {
            val downloads = File(folder, DOWNLOADS).apply { mkdirs() }
            val part = File(downloads, "${language.code}.$attempt$PART")
            try {
                val digest = MessageDigest.getInstance(SHA_256)
                get(urlOf(language)).use { input ->
                    part.outputStream().use { output ->
                        copy(input, output, digest, language)
                        // On the disk before it's given its place, so a crash can't leave a model
                        // cut short there, the size it should be.
                        output.fd.sync()
                    }
                }
                val sha256 = digest.digest().toHexString()
                if (part.length() != language.size || sha256 != language.sha256) {
                    throw IOException("${language.code} isn't the model pinned")
                }
                ensureActive()
                // Given its place and said to be installed together, so a Cancel too late to stop
                // it can't leave it there, said to be available.
                withContext(NonCancellable) {
                    val model = modelOf(language.code).apply { parentFile?.mkdirs() }
                    if (!part.renameTo(model)) throw IOException("No room for ${language.code}")
                    set(language.code, LanguageState.Installed)
                }
            } finally {
                part.delete()
            }
        }

    /**
     * Copies [input] to [output] and through [digest], no further than [language]'s size, saying
     * how far it's got at each whole percent, so a slow e-ink screen isn't redrawn for every read.
     */
    private suspend fun copy(
        input: InputStream,
        output: OutputStream,
        digest: MessageDigest,
        language: Language,
    ) {
        val buffer = ByteArray(CHUNK)
        var done = 0L
        var shown = -1L
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = input.read(buffer)
            if (read < 0) break
            done += read
            // More than the pin says is already not the model: it's not read any further.
            if (done > language.size) throw IOException("${language.code} is too big")
            output.write(buffer, 0, read)
            digest.update(buffer, 0, read)
            val percent = done * PERCENT / language.size.coerceAtLeast(1)
            if (percent != shown) {
                shown = percent
                state.update { now ->
                    if (now?.get(language.code) is LanguageState.Downloading) {
                        now.with(language.code, LanguageState.Downloading(done))
                    } else now
                }
            }
        }
    }

    companion object {
        /**
         * The tessdata_fast commit the languages are pinned to: its newest, from August 2024. The
         * fast models are Tesseract's integer versions of its best ones, a few times faster and a
         * fraction of the size, for a little less accuracy, which suits a phone or an e-ink reader.
         */
        const val COMMIT = "87416418657359cb625c412a48b6e1d6d41c29bd"

        /** Where [language]'s model is, at the commit it's pinned to. */
        fun urlOf(language: Language) =
            "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/$COMMIT/" +
                language.code +
                MODEL

        /** The language offered first for [locale]: its own, if it's offered, or else English. */
        fun suggestedFor(locale: Locale, offered: List<Language> = OFFERED): Language =
            offeredFor(locale, offered) ?: offered.first()

        /** [locale]'s own language, if it's [offered]. */
        fun offeredFor(locale: Locale, offered: List<Language> = OFFERED): Language? {
            val code =
                when (locale.language) {
                    "zh" ->
                        if (locale.script == "Hant" || locale.country in TRADITIONAL) "chi_tra"
                        else "chi_sim"
                    "nb",
                    "nn",
                    "no" -> "nor"
                    else ->
                        try {
                            locale.isO3Language
                        } catch (_: MissingResourceException) {
                            null
                        }
                }
            return offered.find { it.code == code }
        }

        private const val DOWNLOADS = "downloads"
        private const val PART = ".part"
        private const val CHUNK = 64 * 1024
        private const val PERCENT = 100
        private const val SHA_256 = "SHA-256"

        /** [file]'s SHA-256, as a pin has it. */
        private fun sha256Of(file: File): String {
            val digest = MessageDigest.getInstance(SHA_256)
            file.forEachBlock(CHUNK) { buffer, read -> digest.update(buffer, 0, read) }
            return digest.digest().toHexString()
        }

        /** Where Chinese is written in traditional characters. */
        private val TRADITIONAL = setOf("TW", "HK", "MO")
    }
}

/** These states with the language [code]'s changed [to] this. */
private fun Map<String, LanguageState>?.with(code: String, to: LanguageState) =
    this?.plus(code to to)

/**
 * The languages offered, tessdata_fast's models at [Languages.COMMIT], each with its size and
 * SHA-256 as downloaded from there: English, the major European languages, Japanese, Chinese and
 * Korean first, then more of Europe's, and Afrikaans, in English alphabetical order.
 */
val OFFERED =
    listOf(
        Language(
            "eng",
            "English",
            "English",
            size = 4113088,
            sha256 = "7d4322bd2a7749724879683fc3912cb542f19906c83bcc1a52132556427170b2",
        ),
        Language(
            "deu",
            "German",
            "Deutsch",
            size = 1525436,
            sha256 = "19d219bbb6672c869d20a9636c6816a81eb9a71796cb93ebe0cb1530e2cdb22d",
        ),
        Language(
            "fra",
            "French",
            "Français",
            size = 1130365,
            sha256 = "ced037562e8c80c13122dece28dd477d399af80911a28791a66a63ac1e3445ca",
        ),
        Language(
            "spa",
            "Spanish",
            "Español",
            size = 2294433,
            sha256 = "6f2e04d02774a18f01bed44b1111f2cd7f3ba7ac9dc4373cd3f898a40ea6b464",
        ),
        Language(
            "ita",
            "Italian",
            "Italiano",
            size = 2701314,
            sha256 = "b8f89e1e785118dac4d51ae042c029a64edb5c3ee42ef73027a6d412748d8827",
        ),
        Language(
            "por",
            "Portuguese",
            "Português",
            size = 1982756,
            sha256 = "c4932b937207a9514b7514d518b931a99938c02a28a5a5a553f8599ed58b7deb",
        ),
        Language(
            "nld",
            "Dutch",
            "Nederlands",
            size = 6050296,
            sha256 = "ced0e5e046a84c908a6aa7accbef9a232c4a5d9a8276691b81c6ee64d02963f6",
        ),
        Language(
            "rus",
            "Russian",
            "Русский",
            size = 3861738,
            sha256 = "e16e5e036cce1d9ec2b00063cf8b54472625b9e14d893a169e2b0dedeb4df225",
        ),
        Language(
            "jpn",
            "Japanese",
            "日本語",
            size = 2471260,
            sha256 = "1f5de9236d2e85f5fdf4b3c500f2d4926f8d9449f28f5394472d9e8d83b91b4d",
        ),
        Language(
            "chi_sim",
            "Chinese (Simplified)",
            "简体中文",
            size = 2469156,
            sha256 = "a5fcb6f0db1e1d6d8522f39db4e848f05984669172e584e8d76b6b3141e1f730",
        ),
        Language(
            "chi_tra",
            "Chinese (Traditional)",
            "繁體中文",
            size = 2366642,
            sha256 = "529c5b5797d64b126065cd55f2bb4c7fd7b15790798091b1ff259941a829330b",
        ),
        Language(
            "kor",
            "Korean",
            "한국어",
            size = 1677415,
            sha256 = "6b85e11d9bbf07863b97b3523b1b112844c43e713df8b66418a081fd1060b3b2",
        ),
        Language(
            "afr",
            "Afrikaans",
            "Afrikaans",
            size = 2652786,
            sha256 = "126d480bfae95be2a911ed4916465e27bde75fea2da631e21b96762e5f239646",
        ),
        Language(
            "cat",
            "Catalan",
            "Català",
            size = 1146012,
            sha256 = "250db73cd5b380d2798581295dc12f20d0828cdb335a65d833d12dfdbf57117d",
        ),
        Language(
            "ces",
            "Czech",
            "Čeština",
            size = 3795684,
            sha256 = "934bcaf97ef3348413263331131c9fa7f55f30db333c711929c124fb635f7e1b",
        ),
        Language(
            "dan",
            "Danish",
            "Dansk",
            size = 2580059,
            sha256 = "acb1fd074487a31d1294fcdfd7d7c673467ffd8aeacb2ccd61ebcbf04eb4e2fa",
        ),
        Language(
            "fin",
            "Finnish",
            "Suomi",
            size = 7865732,
            sha256 = "61a04cd62b507c3d9ae0e1cda399e6715ebf49dea9df47897c8acdcd3bd3e13c",
        ),
        Language(
            "ell",
            "Greek",
            "Ελληνικά",
            size = 1419514,
            sha256 = "4fba8a0b461038d51f1c20d043d4f2ac38c4e778f1b90830847f7bd8fa3ba726",
        ),
        Language(
            "hun",
            "Hungarian",
            "Magyar",
            size = 5296273,
            sha256 = "35067e7cfe102dcdc953f9a758fdfaa6296b17a1ee6d874ee780fa306430b9fb",
        ),
        Language(
            "nor",
            "Norwegian",
            "Norsk",
            size = 3610079,
            sha256 = "0451eb4f8049ae78196806bf878a389a2f40f1386fe038568cf4441226ba6ef2",
        ),
        Language(
            "pol",
            "Polish",
            "Polski",
            size = 4765518,
            sha256 = "c4476cdbc0e33d898d32345122b7be1cbf85ace15f920f06c7714756e1ef79b2",
        ),
        Language(
            "ron",
            "Romanian",
            "Română",
            size = 2376323,
            sha256 = "9adfde6b51ba4b97efd10ea37c3070fd3fc2bad7815e81f5c3c198cd96216cc9",
        ),
        Language(
            "swe",
            "Swedish",
            "Svenska",
            size = 4167034,
            sha256 = "f7304988d41f833efebcc2d529df54b1903ecebbc3da1faabd19a0fddd4fe586",
        ),
        Language(
            "tur",
            "Turkish",
            "Türkçe",
            size = 4550554,
            sha256 = "7393381111e1152420fc4092cb44eef4237580d21b92bf30d7d221aad192c6b7",
        ),
        Language(
            "ukr",
            "Ukrainian",
            "Українська",
            size = 3825102,
            sha256 = "d59e53e2bded32f4445f124b4b00240fcac7e8044c003ab822ccb94f0b3db59b",
        ),
    )
