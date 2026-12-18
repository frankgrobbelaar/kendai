package io.github.frankgrobbelaar.kendai.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.intl.LocaleList
import io.github.frankgrobbelaar.kendai.cleanup.Cleanup
import io.github.frankgrobbelaar.kendai.cleanup.Fixes
import io.github.frankgrobbelaar.kendai.jobs.Job
import io.github.frankgrobbelaar.kendai.recognition.LanguageState
import io.github.frankgrobbelaar.kendai.recognition.OFFERED
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TextRecognitionScreenTest {
    @get:Rule val compose = createComposeRule()

    private val asked = mutableListOf<String>()
    private val actions =
        LanguageActions(
            onDownload = { asked += "download $it" },
            onCancel = { asked += "cancel $it" },
            onRemove = { asked += "remove $it" },
        )

    private fun show(
        vararg states: Pair<String, LanguageState>,
        first: String = "eng",
        needed: Set<String> = emptySet(),
    ) {
        val all = OFFERED.associate { it.code to LanguageState.Available } + states
        compose.setContent {
            KendaiTheme {
                TextRecognitionScreen(
                    state = textRecognitionStateOf(OFFERED, all, first, needed),
                    actions = actions,
                    onBack = {},
                )
            }
        }
    }

    @Test
    fun `a language installed can be removed, and one available downloaded, its size said`() {
        show("eng" to LanguageState.Installed)

        compose.onNodeWithText("Installed · 4.1 MB").assertExists()
        compose.onNodeWithContentDescription("Remove English").performClick()
        compose.onNodeWithText("Deutsch · 1.5 MB").assertExists()
        compose.onNodeWithContentDescription("Download German, 1.5 MB").performClick()

        assertEquals(listOf("remove eng", "download deu"), asked)
    }

    @Test
    fun `a language a waiting Clean up needs is asked about before it's removed`() {
        show(
            "eng" to LanguageState.Installed,
            "deu" to LanguageState.Installed,
            needed = setOf("eng"),
        )

        compose.onNodeWithContentDescription("Remove English").performClick()
        compose.onNodeWithText("Remove English?").assertExists()
        compose.onNodeWithText("Keep it").performClick()
        compose.onNodeWithText("Remove English?").assertDoesNotExist()
        // One no job needs goes at once.
        compose.onNodeWithContentDescription("Remove German").performClick()
        assertEquals(listOf("remove deu"), asked)

        compose.onNodeWithContentDescription("Remove English").performClick()
        compose.onNode(hasText("Remove") and hasAnyAncestor(isDialog())).performClick()

        assertEquals(listOf("remove deu", "remove eng"), asked)
    }

    @Test
    fun `the question goes once its language is removed or no Clean up needs it`() {
        val all = OFFERED.associate { it.code to LanguageState.Available }
        var state by
            mutableStateOf(
                textRecognitionStateOf(
                    OFFERED,
                    all + ("eng" to LanguageState.Installed),
                    "eng",
                    setOf("eng"),
                )
            )
        compose.setContent {
            KendaiTheme { TextRecognitionScreen(state = state, actions = actions, onBack = {}) }
        }

        compose.onNodeWithContentDescription("Remove English").performClick()
        compose.onNodeWithText("Remove English?").assertExists()
        // The Clean up finishes while it's asked.
        state =
            textRecognitionStateOf(
                OFFERED,
                all + ("eng" to LanguageState.Installed),
                "eng",
                emptySet(),
            )
        compose.onNodeWithText("Remove English?").assertDoesNotExist()

        // Asked again, the language is removed meanwhile; it isn't asked again once it's back.
        state =
            textRecognitionStateOf(
                OFFERED,
                all + ("eng" to LanguageState.Installed),
                "eng",
                setOf("eng"),
            )
        compose.onNodeWithContentDescription("Remove English").performClick()
        compose.onNodeWithText("Remove English?").assertExists()
        state = textRecognitionStateOf(OFFERED, all, "eng", setOf("eng"))
        compose.onNodeWithText("Remove English?").assertDoesNotExist()
        state =
            textRecognitionStateOf(
                OFFERED,
                all + ("eng" to LanguageState.Installed),
                "eng",
                setOf("eng"),
            )
        compose.onNodeWithText("Remove English?").assertDoesNotExist()
    }

    @Test
    fun `only Clean ups still to run, recognising text, need their languages`() {
        val recognising =
            Cleanup(Fixes(recognise = true), pages = emptyList(), languages = listOf("eng", "deu"))
        val plain = Cleanup(Fixes(), pages = emptyList(), languages = listOf("fra"))
        fun job(id: Long, status: Job.Status, cleanup: Cleanup?) =
            Job(id = id, into = null, books = emptyList(), status = status, cleanup = cleanup)

        assertEquals(
            setOf("eng", "deu"),
            languagesNeededBy(
                listOf(
                    job(1, Job.Status.Queued, recognising),
                    job(2, Job.Status.Paused, plain),
                    job(3, Job.Status.Saved, recognising.copy(languages = listOf("jpn"))),
                )
            ),
        )
    }

    @Test
    fun `a language downloading says how far it's got, and can be stopped`() {
        show("deu" to LanguageState.Downloading(bytesDone = 762_718))

        compose.onNodeWithText("Downloading · 763 KB of 1.5 MB").assertExists()
        compose
            .onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(0.5f, 0f..1f)))
            .assertRangeInfoEquals(ProgressBarRangeInfo(0.5f, 0f..1f))
        compose.onNodeWithContentDescription("Download German, 1.5 MB").assertDoesNotExist()
        compose.onNodeWithContentDescription("Stop downloading German").performClick()

        assertEquals(listOf("cancel deu"), asked)
    }

    @Test
    fun `a download that failed says so, and can be tried again`() {
        show("fra" to LanguageState.Failed)

        compose.onNodeWithText("Didn't download. Try again.").assertExists()
        compose.onNodeWithContentDescription("Download French, 1.1 MB").performClick()

        assertEquals(listOf("download fra"), asked)
    }

    @Test
    fun `More languages lists the rest`() {
        show()

        compose.onNodeWithText("Korean").assertDoesNotExist()
        compose.onNodeWithText("More languages").performScrollTo().performClick()

        compose.onNodeWithText("Korean").performScrollTo().assertExists()
        compose.onNodeWithText("More languages").assertDoesNotExist()
    }

    @Test
    fun `the device's own language is offered first, and one downloading is never out of sight`() {
        val states =
            OFFERED.associate { it.code to LanguageState.Available } +
                ("kor" to LanguageState.Downloading()) +
                ("eng" to LanguageState.Installed)

        val state = textRecognitionStateOf(OFFERED, states, first = "jpn")

        assertEquals(listOf("eng"), state.installed?.map { it.language.code })
        assertEquals("jpn", state.available.first().language.code)
        assertEquals(OFFERED.size - 1, state.available.size)
        assertEquals(listOf("jpn", "deu", "fra", "kor"), state.fewer.map { it.language.code })
    }

    @Test
    fun `a language's own name is tagged with its locale, as Han characters' shapes differ`() {
        show(first = "jpn")

        val detail =
            compose
                .onNodeWithText("日本語 · ", substring = true)
                .fetchSemanticsNode()
                .config[SemanticsProperties.Text]
                .single()
        val name = detail.spanStyles.single()
        assertEquals("日本語", detail.substring(name.start, name.end))
        assertEquals(LocaleList("ja"), name.item.localeList)
        // Chinese by its script.
        assertEquals(
            listOf("ja", "zh-Hans", "zh-Hant", "ko"),
            listOf("jpn", "chi_sim", "chi_tra", "kor").map { code ->
                OFFERED.single { it.code == code }.tag
            },
        )
    }

    @Test
    fun `nothing is listed until the models kept are found`() {
        assertNull(textRecognitionStateOf(OFFERED, null, first = "eng").installed)
    }
}
