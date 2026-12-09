@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.navigator.common.Decoration
import org.readium.navigator.common.DecorationListener
import org.readium.navigator.common.DecorationLocation
import org.readium.navigator.common.InputListener
import org.readium.navigator.common.Overflow
import org.readium.navigator.common.OverflowController
import org.readium.navigator.common.TapContext
import org.readium.navigator.common.TapEvent
import org.readium.r2.navigator.preferences.Axis
import org.readium.r2.navigator.preferences.ReadingProgression
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.util.Url
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The taps on a page 400 dp wide, whose sides Readium turns, as it does on a device. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class PageTapsTest {
    @get:Rule val compose = createComposeRule()

    private val turned = mutableListOf<String>()
    private val onPage = mutableListOf<DpOffset>()
    private val opened = mutableListOf<String>()
    private var now = 0L
    private val selection = TextSelection(clock = { now })
    private lateinit var taps: PageTaps

    /** Pages that turn either way, as in the middle of a book. */
    private val pages =
        object : OverflowController {
            override val overflow =
                object : Overflow {
                    override val readingProgression = ReadingProgression.LTR
                    override val scroll = false
                    override val axis = Axis.HORIZONTAL
                }
            override val canMoveForward = true
            override val canMoveBackward = true

            override suspend fun moveForward() {
                turned += "forward"
            }

            override suspend fun moveBackward() {
                turned += "backward"
            }
        }

    @Before
    fun showPage() {
        compose.setContent {
            val pageTaps =
                rememberPageTaps(
                    controller = pages,
                    taps =
                        object : InputListener {
                            override fun onTap(event: TapEvent, context: TapContext) {
                                onPage += event.offset
                            }
                        },
                    selection = selection,
                    onHighlight = { opened += it },
                )
            taps = pageTaps
            Box(Modifier.size(WIDTH, HEIGHT).then(pageTaps.placing))
        }
    }

    @Test
    fun `a tap on a highlight opens it, even at the page's side, where other taps turn it`() {
        tapMark(HIGHLIGHTS, id = "mark-1", at = side)
        tapMark(HIGHLIGHTS, id = "mark-2", at = middle)
        tap(side)

        assertEquals(listOf("mark-1", "mark-2"), opened)
        assertEquals(listOf("backward"), turned)
        assertEquals(emptyList<DpOffset>(), onPage)
    }

    @Test
    fun `a tap on another mark, as the sentence read aloud, is a tap on the page`() {
        tapMark(READ_ALOUD, id = READ_ALOUD, at = otherSide)
        tapMark(READ_ALOUD, id = READ_ALOUD, at = middle)

        assertEquals(listOf("forward"), turned)
        assertEquals(listOf(middle), onPage)
        assertEquals(emptyList<String>(), opened)
    }

    @Test
    fun `while text is selected, a tap anywhere only puts the selection away`() {
        selection.onCreateActionMode(null, null)

        tap(middle)
        tap(side)
        tapMark(HIGHLIGHTS, id = "mark-1", at = middle)
        tapMark(READ_ALOUD, id = READ_ALOUD, at = side)

        assertEquals(emptyList<String>(), turned + opened)
        assertEquals(emptyList<DpOffset>(), onPage)
    }

    @Test
    fun `a tap a moment after the selection's gone only puts it away, as it may come after`() {
        selection.onCreateActionMode(null, null)
        now = 1_000L
        selection.onDestroyActionMode(null)

        now = 1_300L
        tap(side)
        tapMark(HIGHLIGHTS, id = "mark-1", at = middle)
        now = 1_500L
        tap(middle)

        assertEquals(emptyList<String>(), turned + opened)
        assertEquals(listOf(middle), onPage)
    }

    /** Within Readium's sides: 30% of the page's width, more than its least, 80 dp. */
    private val side = DpOffset(110.dp, 300.dp)
    private val otherSide = DpOffset(WIDTH - 110.dp, 300.dp)
    private val middle = DpOffset(200.dp, 300.dp)

    private fun tap(at: DpOffset) {
        compose.runOnIdle { taps.onTap(TapEvent(at), TapContext(DpSize(WIDTH, HEIGHT))) }
        compose.waitForIdle()
    }

    private fun tapMark(group: String, id: String, at: DpOffset) {
        compose.runOnIdle {
            taps.onDecorationActivated(
                DecorationListener.OnActivatedEvent(
                    decoration = Decoration(Decoration.Id(id), Words, PageMark("")),
                    group = group,
                    offset = at,
                )
            )
        }
        compose.waitForIdle()
    }

    private object Words : DecorationLocation {
        override val href: Url = checkNotNull(Url("text.xhtml"))
    }

    private companion object {
        val WIDTH = 400.dp
        val HEIGHT = 800.dp
    }
}
