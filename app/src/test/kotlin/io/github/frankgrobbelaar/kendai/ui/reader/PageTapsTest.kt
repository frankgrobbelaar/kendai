@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.navigator.common.Decoration
import org.readium.navigator.common.DecorationListener
import org.readium.navigator.common.DecorationLocation
import org.readium.navigator.common.InputListener
import org.readium.navigator.common.TapContext
import org.readium.navigator.common.TapEvent
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.util.Url
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PageTapsTest {
    private val turned = mutableListOf<DpOffset>()
    private val onPage = mutableListOf<DpOffset>()
    private val opened = mutableListOf<String>()
    private var selecting = false

    private val highlightOrPage =
        HighlightOrPage(
            taps =
                object : InputListener {
                    override fun onTap(event: TapEvent, context: TapContext) {
                        onPage += event.offset
                    }
                },
            onHighlight = { opened += it },
        )

    /** Readium's taps, as on a page: one at the left side turns back; any other goes on. */
    private val readium =
        object : InputListener {
            override fun onTap(event: TapEvent, context: TapContext) {
                if (event.offset.x < SIDE) turned += event.offset
                else highlightOrPage.onTap(event, context)
            }
        }

    private val taps =
        PageTaps({ readium }, highlightOrPage, selecting = { selecting }, density = Density(2f))

    @Test
    fun `a tap on a highlight opens it`() {
        taps.onDecorationActivated(tap(HIGHLIGHTS, id = "mark-1", at = middle))

        assertEquals(listOf("mark-1"), opened)
        assertEquals(emptyList<DpOffset>(), onPage)
    }

    @Test
    fun `a tap on a highlight at the page's side turns the page, and the next tap is the page's`() {
        taps.onDecorationActivated(tap(HIGHLIGHTS, id = "mark-1", at = side))
        taps.onTap(TapEvent(middle), TapContext(DpSize(400.dp, 800.dp)))

        assertEquals(listOf(side), turned)
        assertEquals(listOf(middle), onPage)
        assertEquals(emptyList<String>(), opened)
    }

    @Test
    fun `a tap on another mark, as the sentence read aloud, is a tap on the page`() {
        taps.onDecorationActivated(tap(READ_ALOUD, id = READ_ALOUD, at = middle))

        assertEquals(listOf(middle), onPage)
        assertEquals(emptyList<String>(), opened)
    }

    @Test
    fun `while text is selected, a tap on a mark leaves the page be`() {
        selecting = true

        taps.onDecorationActivated(tap(HIGHLIGHTS, id = "mark-1", at = middle))
        taps.onDecorationActivated(tap(HIGHLIGHTS, id = "mark-1", at = side))

        assertEquals(emptyList<DpOffset>(), turned + onPage)
        assertEquals(emptyList<String>(), opened)
    }

    private val middle = DpOffset(200.dp, 300.dp)
    private val side = DpOffset(10.dp, 300.dp)

    private fun tap(group: String, id: String, at: DpOffset) =
        DecorationListener.OnActivatedEvent(
            decoration = Decoration(Decoration.Id(id), Words, PageMark("")),
            group = group,
            offset = at,
        )

    private object Words : DecorationLocation {
        override val href: Url = checkNotNull(Url("text.xhtml"))
    }

    private companion object {
        val SIDE = 50.dp
    }
}
