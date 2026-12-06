package io.github.frankgrobbelaar.kendai.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.core.content.FileProvider
import io.github.frankgrobbelaar.kendai.R
import java.io.File

/**
 * Hands a downloaded update to Android's own installer, rather than to any app that says it takes
 * APKs. The installer asks to confirm it, and checks it's signed as the kendai installed is.
 */
internal fun installUpdate(context: Context, apk: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
    val install =
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.packageManager
        .queryIntentActivities(install, PackageManager.MATCH_SYSTEM_ONLY)
        .firstOrNull()
        ?.activityInfo
        ?.let { install.setClassName(it.packageName, it.name) }
    try {
        context.startActivity(install)
    } catch (_: ActivityNotFoundException) {
        // The update stays downloaded, with Install to try again.
        Toast.makeText(context, R.string.update_no_installer, Toast.LENGTH_LONG).show()
    }
}

private const val APK = "application/vnd.android.package-archive"
