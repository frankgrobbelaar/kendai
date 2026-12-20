package io.github.frankgrobbelaar.kendai.sync

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.places.DevicePlaceEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog

/** Each device says what it's called and what kind it is, and Settings › Sync lists them. */
@RunWith(RobolectricTestRunner::class)
class DeviceNamesTest {
    private val synced = SyncDevices()

    private fun TestScope.device(id: String, name: String, kind: DeviceKind = DeviceKind.Phone) =
        synced.device(this, id).apply { named = UserDevice(name, kind) }

    @After fun closeDevices() = synced.close()

    @Test
    fun `each device lists itself first, then the others by name`() = runTest {
        val phone = device("phone", "Galaxy S24")
        val tablet = device("tablet", "Galaxy Tab", DeviceKind.Tablet)
        val reader = device("reader", "BOOX Go", DeviceKind.EReader)
        phone.syncs()
        tablet.syncs()
        reader.syncs()
        phone.syncs()
        tablet.syncs()

        assertEquals(
            listOf(
                UserDevice("Galaxy S24", DeviceKind.Phone),
                UserDevice("BOOX Go", DeviceKind.EReader),
                UserDevice("Galaxy Tab", DeviceKind.Tablet),
            ),
            phone.sync.state.first().devices,
        )
        assertEquals(
            listOf("Galaxy Tab", "BOOX Go", "Galaxy S24"),
            tablet.sync.state.first().devices.map { it.name },
        )
    }

    @Test
    fun `a device says what it is again once a day has gone by, or as soon as it changes`() =
        runTest {
            val phone = device("phone", "Galaxy S24")
            phone.syncs()
            val first = synced.devicesThere()

            phone.now += DAY - 1
            phone.syncs()

            assertEquals(first, synced.devicesThere())

            phone.now += 1
            phone.syncs()

            assertEquals(1_000L + DAY, synced.devicesThere().devices.single().at)

            phone.named = UserDevice("Frank's phone", DeviceKind.Phone)
            phone.syncs()

            assertEquals("Frank's phone", synced.devicesThere().devices.single().name)
            assertEquals("Frank's phone", phone.sync.state.first().devices.single().name)
        }

    @Test
    fun `a clock put back leaves what the device said till it catches up, but a new name wins`() =
        runTest {
            val phone = device("phone", "Galaxy S24")
            phone.now = 10 * DAY
            phone.syncs()
            phone.now = 2 * DAY
            phone.syncs()

            assertEquals(10 * DAY, synced.devicesThere().devices.single().at)

            phone.named = UserDevice("Frank's phone", DeviceKind.Phone)
            phone.syncs()

            val said = synced.devicesThere().devices.single()
            assertEquals("Frank's phone", said.name)
            assertEquals(10 * DAY + 1, said.at)
        }

    @Test
    fun `only devices that synced in the last 30 days are listed, but all stay in the folder`() =
        runTest {
            val phone = device("phone", "Galaxy S24")
            val tablet = device("tablet", "Galaxy Tab")
            val reader = device("reader", "BOOX Go")
            tablet.syncs()
            reader.now = 20 * DAY
            reader.syncs()
            phone.now = 31 * DAY + 1_000L
            phone.syncs()

            assertEquals(
                listOf("Galaxy S24", "BOOX Go"),
                phone.sync.state.first().devices.map { it.name },
            )
            assertEquals(
                listOf("phone", "reader", "tablet"),
                synced.devicesThere().devices.map { it.device },
            )
        }

    @Test
    fun `what another device says of this one doesn't count, and a kind not known is none`() =
        runTest {
            synced.put(
                DEVICES,
                DevicesFile.serializer(),
                DevicesFile(
                    SYNC_VERSION,
                    listOf(
                        SyncedDevice("phone", 5_000L, "Not the phone", "phone"),
                        SyncedDevice("watch", 500L, "Pixel Watch", "watch"),
                    ),
                ),
            )
            val phone = device("phone", "Galaxy S24")
            phone.syncs()

            assertEquals(
                listOf(UserDevice("Galaxy S24", DeviceKind.Phone), UserDevice("Pixel Watch", null)),
                phone.sync.state.first().devices,
            )
            assertEquals(
                listOf("Galaxy S24", "Pixel Watch"),
                synced.devicesThere().devices.map { it.name },
            )
        }

    @Test
    fun `devices kept that can't be read are none, till the next sync keeps them again`() =
        runTest {
            val store = MemoryStore()
            val phone =
                synced.device(this, "phone", store = store).apply {
                    named = UserDevice("Galaxy S24", DeviceKind.Phone)
                }
            device("tablet", "Galaxy Tab").syncs()
            phone.syncs()
            store.edit { it[stringPreferencesKey("devices")] = """{"version": 1, "devices": [""" }

            assertEquals(listOf("Galaxy S24"), phone.sync.state.first().devices.map { it.name })
            assertNull(phone.sync.elsewhere(MOBY).first())

            phone.syncs()

            assertEquals(
                listOf("Galaxy S24", "Galaxy Tab"),
                phone.sync.state.first().devices.map { it.name },
            )
        }

    @Test
    fun `devices kept that can't be read aren't said again at each change to sync's settings`() =
        runTest {
            val store = MemoryStore()
            val phone =
                synced.device(this, "phone", store = store).apply {
                    named = UserDevice("Galaxy S24", DeviceKind.Phone)
                }
            store.edit { it[stringPreferencesKey("devices")] = """{"version": 1, "devices": [""" }
            ShadowLog.clear()

            repeat(3) { phone.sync.state.first() }

            assertEquals(emptyList<ShadowLog.LogItem>(), ShadowLog.getLogsForTag("SyncSettings"))
        }

    @Test
    fun `a device forgotten is listed no more, on any device, but comes back if it syncs again`() =
        runTest {
            val phone = device("phone", "Galaxy S24")
            val tablet = device("tablet", "Galaxy Tab")
            // A phone reinstalled, under its new id, and its old one.
            val before = device("before", "Pixel 7")
            val pixel = device("pixel", "Pixel 7")
            before.syncs()
            pixel.syncs()
            tablet.syncs()
            phone.syncs()
            assertEquals(
                listOf("tablet", "before", "pixel"),
                phone.sync.state.first().others.map { it.id },
            )

            phone.sync.forget("before")
            phone.syncs()
            tablet.syncs()

            assertEquals(
                listOf("Galaxy S24", "Galaxy Tab", "Pixel 7"),
                phone.sync.state.first().devices.map { it.name },
            )
            assertEquals(
                listOf("Galaxy Tab", "Galaxy S24", "Pixel 7"),
                tablet.sync.state.first().devices.map { it.name },
            )
            // Said in words an older kendai reads, and writes again, as they are.
            assertEquals(
                SyncedDevice("before", 1_001L, "Pixel 7", "forgotten"),
                synced.devicesThere().devices.single { it.device == "before" },
            )

            // It still syncs, after all: it takes that it was forgotten, and says itself again.
            before.syncs()
            before.syncs()
            phone.syncs()

            assertEquals(
                listOf("tablet", "before", "pixel"),
                phone.sync.state.first().others.map { it.id },
            )
        }

    @Test
    fun `another folder starts with this device alone, and none are listed once sync stops`() =
        runTest {
            val phone = device("phone", "Galaxy S24")
            val tablet = device("tablet", "Galaxy Tab")
            tablet.syncs()
            phone.syncs()
            synced.server.folder("/Other")

            phone.sync.syncThrough("/Other")
            phone.sync.syncSoon().await()

            assertEquals(listOf("Galaxy S24"), phone.sync.state.first().devices.map { it.name })

            phone.sync.stop()

            assertEquals(emptyList<UserDevice>(), phone.sync.state.first().devices)
        }

    @Test
    fun `places the old folder's devices left are gone once another folder's chosen, the new one's come`() =
        runTest {
            val phone = device("phone", "Galaxy S24")
            val tablet = device("tablet", "Galaxy Tab", DeviceKind.Tablet)
            val reader = device("reader", "BOOX Go", DeviceKind.EReader)
            phone.places.keep(TYPEE, at(0.2))
            tablet.places.keep(MOBY, at(0.5))
            tablet.syncs()
            phone.syncs()
            assertEquals("Galaxy Tab", phone.sync.elsewhere(MOBY).first()?.device?.name)
            synced.server.folder("/Other")
            reader.places.keep(OMOO, at(0.7))
            reader.sync.syncThrough("/Other")
            reader.sync.syncSoon().await()

            phone.sync.syncThrough("/Other")

            assertNull(phone.sync.elsewhere(MOBY).first())
            assertEquals(0.2, phone.places.of(TYPEE)?.locations?.totalProgression)

            phone.sync.syncSoon().await()

            assertNull(phone.sync.elsewhere(MOBY).first())
            assertEquals("BOOX Go", phone.sync.elsewhere(OMOO).first()?.device?.name)
        }

    @Test
    fun `a place from a device with no entry in the devices' file still offers another device`() =
        runTest {
            val phone = device("phone", "Galaxy S24")
            phone.syncs()
            phone.database
                .syncedBooks()
                .putDevicePlaces(
                    listOf(
                        DevicePlaceEntity(MOBY, "ghost", at(0.5).toJSON().toString(), 0.5, 2_000L)
                    )
                )

            val offered = phone.sync.elsewhere(MOBY).first()

            assertNull(offered?.device)
            assertEquals(2_000L, offered?.savedAt)
        }
}
