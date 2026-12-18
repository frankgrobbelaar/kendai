package io.github.frankgrobbelaar.kendai.ui.reader

import io.github.frankgrobbelaar.kendai.EinkMode
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.MemoryStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TapZonesViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val settings = KendaiSettings(MemoryStore())

    @Test
    fun `in e-ink, the tap zones show until they're seen`() = runTest {
        settings.setEinkMode(EinkMode.On)
        val zones = TapZonesViewModel(settings, einkScreen = false)
        backgroundScope.launch { zones.shown.collect {} }

        zones.shown.first { it }
        zones.seen()

        zones.shown.first { !it }
        assertTrue(settings.choices.first().tapZonesSeen)
    }

    @Test
    fun `on an e-ink screen left to decide, they show`() = runTest {
        val zones = TapZonesViewModel(settings, einkScreen = true)
        backgroundScope.launch { zones.shown.collect {} }

        zones.shown.first { it }
    }

    @Test
    fun `out of e-ink, they don't show`() = runTest {
        settings.setEinkMode(EinkMode.Off)
        val zones = TapZonesViewModel(settings, einkScreen = true)
        backgroundScope.launch { zones.shown.collect {} }
        runCurrent()

        assertFalse(zones.shown.value)
        // And they would, once e-ink is on.
        settings.setEinkMode(EinkMode.On)
        zones.shown.first { it }
    }
}
