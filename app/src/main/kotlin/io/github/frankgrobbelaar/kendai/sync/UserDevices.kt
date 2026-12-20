package io.github.frankgrobbelaar.kendai.sync

import android.content.Context
import android.os.Build
import android.provider.Settings

/** What kind of device one of the user's is, said in sync files as its [word]. */
enum class DeviceKind(val word: String) {
    Phone("phone"),
    Tablet("tablet"),
    EReader("ereader");

    companion object {
        /**
         * The kind [word] says, or null for one this kendai doesn't know, as a newer one can say.
         */
        fun of(word: String): DeviceKind? = entries.find { it.word == word }
    }
}

/**
 * One of the user's devices that sync: what it's called, and what [kind] it is, if kendai knows.
 */
data class UserDevice(val name: String, val kind: DeviceKind?)

/**
 * Another of the user's devices that syncs through the folder: its sync [id], what it said it is
 * ([device]), and when it last said so, by its clock ([seen]), as it does once a day as it syncs.
 */
data class OtherDevice(val id: String, val device: UserDevice, val seen: Long)

/**
 * Where another of the user's devices left a book, as sync brought it: Readium's [locator] for the
 * place, as JSON, when it was kept there ([savedAt]), and the [device] it was left on, as it last
 * said it is, if it has; [alike] if that's the same kind of device as this one.
 */
data class Elsewhere(
    val locator: String,
    val savedAt: Long,
    val device: UserDevice?,
    val alike: Boolean,
)

/**
 * This device, as the user's others name it: what Android calls it, which the user can change in
 * Android's settings, or else its maker and model; and its [deviceKind].
 */
fun thisDevice(context: Context, einkScreen: Boolean): UserDevice {
    val named = Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
    return UserDevice(
        named?.trim()?.ifEmpty { null } ?: makerAndModel(),
        deviceKind(context, einkScreen),
    )
}

/**
 * What kind of device this is: an e-reader if its screen is e-ink ([einkScreen]), a tablet if it's
 * 600 dp across or more at its narrowest, as Android takes a tablet's to be, or else a phone.
 */
fun deviceKind(context: Context, einkScreen: Boolean): DeviceKind =
    when {
        einkScreen -> DeviceKind.EReader
        context.resources.configuration.smallestScreenWidthDp >= TABLET_WIDTH -> DeviceKind.Tablet
        else -> DeviceKind.Phone
    }

/**
 * The device's [maker] and [model], as "Google Pixel 8", or its model alone when that starts with
 * its maker already.
 */
internal fun makerAndModel(maker: String = Build.MANUFACTURER, model: String = Build.MODEL) =
    if (model.startsWith(maker, ignoreCase = true)) {
        model
    } else {
        "${maker.replaceFirstChar { it.titlecase() }} $model"
    }

/** How wide a screen is at its narrowest, in dp, from which it's a tablet's. */
private const val TABLET_WIDTH = 600
