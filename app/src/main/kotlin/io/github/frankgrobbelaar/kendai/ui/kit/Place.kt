package io.github.frankgrobbelaar.kendai.ui.kit

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.frankgrobbelaar.kendai.R

/** The places at the top of kendai, as the navigation bar and rail show them. */
enum class Place(@param:StringRes val label: Int) {
    Library(R.string.nav_library),
    Jobs(R.string.nav_jobs),
    Settings(R.string.nav_settings);

    /** Its icon, as it's drawn now: in e-ink or not. */
    val icon: ImageVector
        @Composable
        @ReadOnlyComposable
        get() =
            when (this) {
                Library -> KendaiIcons.Library
                Jobs -> KendaiIcons.Jobs
                Settings -> KendaiIcons.Settings
            }
}
