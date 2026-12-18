package io.github.frankgrobbelaar.kendai.sync

import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What this device says it's called, and what kind of device it is. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "sw360dp")
class UserDevicesTest {
    private val context = RuntimeEnvironment.getApplication()

    private fun named(name: String?) {
        Settings.Global.putString(context.contentResolver, Settings.Global.DEVICE_NAME, name)
    }

    @Test
    fun `a device is called what Android calls it, and is a phone on a narrow screen`() {
        named(" Galaxy S24 ")

        assertEquals(UserDevice("Galaxy S24", DeviceKind.Phone), thisDevice(context, false))
    }

    @Test
    @Config(qualifiers = "sw600dp")
    fun `a screen 600 dp across at its narrowest is a tablet's, and an e-ink one an e-reader's`() {
        named("Galaxy Tab")

        assertEquals(DeviceKind.Tablet, thisDevice(context, einkScreen = false).kind)
        assertEquals(DeviceKind.EReader, thisDevice(context, einkScreen = true).kind)
    }

    @Test
    fun `a device Android has no name for is called by its maker and model`() {
        named(" ")

        assertEquals(makerAndModel(), thisDevice(context, false).name)
        assertEquals("Google Pixel 8", makerAndModel("Google", "Pixel 8"))
        assertEquals("Samsung SM-S921B", makerAndModel("samsung", "SM-S921B"))
        assertEquals("ONYX NoteAir3C", makerAndModel("Onyx", "ONYX NoteAir3C"))
    }

    @Test
    fun `a kind is said in a word, and one not known is none`() {
        assertEquals(DeviceKind.EReader, DeviceKind.of("ereader"))
        assertEquals(null, DeviceKind.of("watch"))
    }
}
