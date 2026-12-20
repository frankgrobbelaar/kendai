package io.github.frankgrobbelaar.kendai.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.frankgrobbelaar.kendai.ReadingDefaults
import io.github.frankgrobbelaar.kendai.ReadingKind
import io.github.frankgrobbelaar.kendai.TapSides
import io.github.frankgrobbelaar.kendai.speech.VoiceChoice
import io.github.frankgrobbelaar.kendai.ui.reader.LookActions
import io.github.frankgrobbelaar.kendai.ui.settings.DefaultVoice
import io.github.frankgrobbelaar.kendai.ui.settings.ReadingDefaultsScreen
import io.github.frankgrobbelaar.kendai.ui.settings.ReadingDefaultsUiState
import io.github.frankgrobbelaar.kendai.ui.settings.VoiceActions
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class ReadingDefaultsScreenTest {
    @get:Rule val compose = createComposeRule()

    private val asked = mutableListOf<String>()

    /** What the page shows, which a test can change once it's showing. */
    private var state by mutableStateOf(ReadingDefaultsUiState())

    private fun show(shown: ReadingDefaultsUiState) {
        state = shown
        compose.setContent {
            KendaiTheme {
                ReadingDefaultsScreen(
                    state = state,
                    onBack = { asked += "back" },
                    onScrolling = { kind, scroll -> asked += "$kind scroll $scroll" },
                    onTapSides = { asked += "taps $it" },
                    onFullRefresh = { asked += "refresh $it" },
                    onVolumeTurnsPages = { asked += "volume $it" },
                    onScreenOn = { kind, on -> asked += "$kind screen on $on" },
                    lookActions =
                        LookActions(
                            setTheme = { asked += "theme $it" },
                            setFont = { asked += "font $it" },
                            stepSize = { asked += "size $it" },
                            setSpacing = { asked += "spacing $it" },
                            setMargins = { asked += "margins $it" },
                            setJustify = { asked += "justify $it" },
                        ),
                    voiceActions =
                        VoiceActions(
                            choose = { asked += "voice ${it.number}" },
                            sample = { asked += "sample ${it.number}" },
                            stopSample = {},
                            refresh = {},
                        ),
                )
            }
        }
    }

    @Test
    fun `books turn pages and PDFs scroll, and each one's menu changes that`() {
        show(ReadingDefaultsUiState())

        compose.onNode(hasText("Books") and hasText("Pages")).performClick()
        compose.onNode(hasText("Scrolling") and hasAnyAncestor(isPopup())).performClick()
        compose.onNode(hasText("PDFs") and hasText("Scrolling")).performClick()
        compose.onNode(hasText("Pages") and hasAnyAncestor(isPopup())).performClick()

        assertEquals(listOf("Books scroll true", "Pdfs scroll false"), asked)
    }

    @Test
    fun `the look set here, theme, font, size, spacing, margins and justifying, is every book's`() {
        show(ReadingDefaultsUiState())

        compose.onNodeWithText("Sepia").performClick()
        compose.onNodeWithContentDescription("Font, Literata").performClick()
        compose
            .onNode(hasText("Atkinson Hyperlegible") and hasAnyAncestor(isPopup()))
            .performClick()
        compose.onNodeWithContentDescription("Larger text").performClick()
        compose.onNodeWithContentDescription("Loose").performClick()
        compose.onNodeWithContentDescription("Wide").performClick()
        compose.onNodeWithText("Justify text").assertIsOn().performClick()

        assertEquals(
            listOf(
                "theme Sepia",
                "font AtkinsonHyperlegible",
                "size 1",
                "spacing Loose",
                "margins Wide",
                "justify false",
            ),
            asked,
        )
    }

    @Test
    fun `in e-ink mode, which is black on white, there are no themes to choose`() {
        show(ReadingDefaultsUiState(einkOn = true))

        compose.onNodeWithText("Sepia").assertDoesNotExist()
        compose.onNodeWithContentDescription("Font, Literata").assertExists()
    }

    @Test
    fun `tap zones say what each side does, and Change chooses another way, ticked`() {
        show(ReadingDefaultsUiState())

        compose
            .onNodeWithText("Left goes back, right goes on, and the middle shows the bars.")
            .assertExists()
        compose.onNodeWithContentDescription("Change tap zones").performClick()
        compose.onNode(hasText("Left goes back") and hasAnyAncestor(isPopup())).assertIsSelected()
        compose.onNode(hasText("Both sides go on") and hasAnyAncestor(isPopup())).performClick()

        assertEquals(listOf("taps BothOn"), asked)
    }

    @Test
    fun `in e-ink, full refresh is every 6 pages at first, and Change chooses another`() {
        show(ReadingDefaultsUiState(einkOn = true))

        compose
            .onNodeWithText(
                "Every 6 pages, the screen flashes black, then white, to clear what earlier " +
                    "pages left."
            )
            .performScrollTo()
            .assertExists()
        compose
            .onNodeWithContentDescription("Change how often the screen is fully refreshed")
            .performClick()
        compose.onNode(hasText("Every 6 pages") and hasAnyAncestor(isPopup())).assertIsSelected()
        compose.onNode(hasText("Every 12 pages") and hasAnyAncestor(isPopup())).performClick()

        assertEquals(listOf("refresh Every12"), asked)
    }

    @Test
    fun `full refresh is only for e-ink`() {
        show(ReadingDefaultsUiState())

        compose.onNodeWithText("Full refresh").assertDoesNotExist()
    }

    @Test
    fun `with neither side turning, the row says how pages turn`() {
        show(ReadingDefaultsUiState(defaults = ReadingDefaults(tapSides = TapSides.Neither)))

        compose
            .onNodeWithText("A tap anywhere shows the bars; swipe or use the keys to turn pages.")
            .assertExists()
    }

    @Test
    fun `the read-aloud voice is named as its sheet numbers it, and chosen there`() {
        val voices = listOf(1, 2).map { VoiceChoice("en-x-$it-local", Locale.UK, it) }
        show(
            ReadingDefaultsUiState(
                voice = DefaultVoice(Locale.ENGLISH, voices, chosen = voices[0], found = true)
            )
        )

        compose.onNode(hasText("Voice") and hasText("Voice 1")).performScrollTo().performClick()
        compose.onNodeWithContentDescription("Listen to Voice 2").performClick()
        compose.onNodeWithText("Voice 2").performClick()

        assertEquals(listOf("sample 2", "voice 2"), asked)
    }

    @Test
    fun `Voice opens its sheet at once, saying the voices are being looked for till they're found`() {
        show(ReadingDefaultsUiState(voice = DefaultVoice(Locale.ENGLISH)))

        compose.onNodeWithText("Voice").performScrollTo().performClick()
        // TalkBack hears the words change, from looking to the voices found.
        val polite =
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        compose
            .onNodeWithText("Looking for the voices on this phone that read English…")
            .assert(polite)

        val voices = listOf(1, 2).map { VoiceChoice("en-x-$it-local", Locale.UK, it) }
        state = state.copy(voice = DefaultVoice(Locale.ENGLISH, voices, voices[0], found = true))
        compose.onNodeWithText("Voice 2").assertExists()
        compose
            .onNodeWithText("The voices on this phone that read English", substring = true)
            .assert(polite)
    }

    @Test
    fun `the volume keys turn pages until they're switched off`() {
        show(ReadingDefaultsUiState())

        compose.onNodeWithText("Volume keys turn pages").assertIsOn().performClick()

        assertEquals(listOf("volume false"), asked)
    }

    @Test
    fun `keeping the screen on says for which kinds, and its sheet switches each`() {
        // Guides keep it on to start with, as they're read beside a game.
        show(ReadingDefaultsUiState())
        compose.onNodeWithText("Guides only").assertExists()

        compose.onNodeWithText("Keep the screen on").performScrollTo().performClick()
        compose.onNodeWithText("Comics").performClick()

        assertEquals(listOf("Comics screen on true"), asked)
    }

    @Test
    fun `with no kind keeping the screen on, it's off`() {
        show(ReadingDefaultsUiState(ReadingDefaults(screenOn = emptySet())))
        compose.onNodeWithText("Off").assertExists()
    }

    @Test
    fun `the one kind that keeps the screen on is named alone`() {
        show(ReadingDefaultsUiState(ReadingDefaults(screenOn = setOf(ReadingKind.Pdfs))))
        compose.onNodeWithText("PDFs only").assertExists()
    }

    @Test
    fun `two kinds that keep the screen on are named together`() {
        val both = ReadingDefaults(screenOn = setOf(ReadingKind.Pdfs, ReadingKind.Books))
        show(ReadingDefaultsUiState(both))
        compose.onNodeWithText("Books · PDFs").assertExists()
    }

    @Test
    fun `in e-ink mode every book turns pages, so there's no scrolling to choose`() {
        show(ReadingDefaultsUiState(einkOn = true))

        compose.onNode(hasText("Books") and hasText("Pages")).assertDoesNotExist()
        compose.onNodeWithText("Volume keys turn pages").assertExists()
    }
}
