package io.github.frankgrobbelaar.kendai.ui.servers

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect

/**
 * Android 17 keeps apps off the local network until the user allows it, so a NAS at home needs the
 * permission; servers reached through Tailscale don't. Earlier Android versions don't ask.
 */
object LocalNetwork {
    // Written out: the constant is new in Android 17 and would be inlined into older builds.
    const val PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"

    fun allowed(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN ||
            ContextCompat.checkSelfPermission(context, PERMISSION) ==
                PackageManager.PERMISSION_GRANTED

    /**
     * Whether [host] is on the home network as far as its name says: a private or link-local
     * address, a name ending in .local or .lan, or a bare name. Tailscale's 100.64/10 addresses and
     * .ts.net names aren't; Android lets those through. Nor is the phone itself, such as an SFTP
     * server in Termux: the permission is about the network around it.
     */
    fun looksLocal(host: String): Boolean {
        val name = bare(host)
        return when {
            ipv4Of(name) != null || ':' in name -> plainlyLocal(name)
            name.endsWith(".ts.net") || name == LOCALHOST -> false
            else -> '.' !in name || LOCAL_ENDINGS.any { name.endsWith(it) }
        }
    }

    /**
     * Whether [host] can only be on the home network: a private or link-local address, or a name
     * ending in .local. Kept off the home network, kendai says so at once rather than trying one; a
     * bare name or one ending in .lan may yet be a name Tailscale gives.
     */
    fun plainlyLocal(host: String): Boolean {
        val name = bare(host)
        val numbers = ipv4Of(name)
        return when {
            numbers != null -> isPrivate(numbers[0], numbers[1])
            ':' in name -> IPV6_LOCAL.any { name.startsWith(it) }
            else -> name.endsWith(".local")
        }
    }

    /** [host] without spaces, an IPv6 address's brackets or capitals. */
    private fun bare(host: String) = host.trim().trimStart('[').trimEnd(']').lowercase()

    /** The four numbers of [name], if it's an IPv4 address. */
    private fun ipv4Of(name: String): List<Int>? =
        name
            .split('.')
            .mapNotNull { it.toIntOrNull() }
            .takeIf {
                it.size == IPV4_PARTS && name.count { char -> char == '.' } == IPV4_PARTS - 1
            }

    private fun isPrivate(first: Int, second: Int) =
        first == PRIVATE_A ||
            (first == PRIVATE_B && second in PRIVATE_B_SECOND) ||
            (first == PRIVATE_C && second == PRIVATE_C_SECOND) ||
            (first == LINK_LOCAL && second == LINK_LOCAL_SECOND)

    private const val IPV4_PARTS = 4
    private const val PRIVATE_A = 10
    private const val PRIVATE_B = 172
    private val PRIVATE_B_SECOND = 16..31
    private const val PRIVATE_C = 192
    private const val PRIVATE_C_SECOND = 168
    private const val LINK_LOCAL = 169
    private const val LINK_LOCAL_SECOND = 254
    private const val LOCALHOST = "localhost"

    /** How link-local (fe80::/10) and unique local (fc00::/7) IPv6 addresses start. */
    private val IPV6_LOCAL = listOf("fe8", "fe9", "fea", "feb", "fc", "fd")
    private val LOCAL_ENDINGS = listOf(".local", ".lan", ".home", ".internal")
}

/**
 * Whether kendai may use the local network, and how to ask. [ask] asks Android and then carries on
 * either way: a server on Tailscale works without it. [allow] is for an Allow button: once Android
 * has stopped asking, it opens kendai's settings instead.
 */
class LocalNetworkAccess(
    val allowed: Boolean,
    val ask: (then: () -> Unit) -> Unit,
    val allow: (then: () -> Unit) -> Unit,
)

/** Local network access, checked again whenever kendai comes back to the front. */
@Composable
fun rememberLocalNetworkAccess(): LocalNetworkAccess {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var allowed by remember { mutableStateOf(LocalNetwork.allowed(context)) }
    var then by remember { mutableStateOf({}) }
    var settingsIfRefused by remember { mutableStateOf(false) }
    val next by rememberUpdatedState(then)
    val request =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            allowed = granted
            val stillAsking =
                activity?.shouldShowRequestPermissionRationale(LocalNetwork.PERMISSION) == true
            if (!granted && !stillAsking && settingsIfRefused) {
                context.startActivity(appSettings(context))
            }
            next()
        }
    LifecycleResumeEffect(Unit) {
        allowed = LocalNetwork.allowed(context)
        onPauseOrDispose {}
    }
    val asking = { action: () -> Unit, orSettings: Boolean ->
        if (LocalNetwork.allowed(context)) {
            action()
        } else {
            then = action
            settingsIfRefused = orSettings
            request.launch(LocalNetwork.PERMISSION)
        }
    }
    return LocalNetworkAccess(
        allowed = allowed,
        ask = { asking(it, false) },
        allow = { asking(it, true) },
    )
}

private fun appSettings(context: Context) =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri())
