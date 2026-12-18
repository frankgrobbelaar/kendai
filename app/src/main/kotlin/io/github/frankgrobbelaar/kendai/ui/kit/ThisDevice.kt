package io.github.frankgrobbelaar.kendai.ui.kit

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.frankgrobbelaar.kendai.EinkScreen
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.sync.DeviceKind
import io.github.frankgrobbelaar.kendai.sync.deviceKind

/**
 * This device in a sentence, by the kind Sync tells the user's other devices it is: "phone",
 * "tablet" or "e-reader", as in "No app on this tablet opens CBZ files."
 */
@Composable
@ReadOnlyComposable
fun deviceWord(): String = stringResource(wordFor(LocalContext.current))

/** [deviceWord], for what's said away from a screen, as a toast is. */
fun deviceWord(context: Context): String = context.getString(wordFor(context))

@StringRes
private fun wordFor(context: Context): Int =
    when (deviceKind(context.applicationContext, EinkScreen.detect())) {
        DeviceKind.Phone -> R.string.device_phone
        DeviceKind.Tablet -> R.string.device_tablet
        DeviceKind.EReader -> R.string.device_ereader
    }
