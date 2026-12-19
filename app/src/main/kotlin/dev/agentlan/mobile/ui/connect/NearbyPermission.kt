package dev.agentlan.mobile.ui.connect

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import dev.agentlan.mobile.ui.theme.findActivity

/**
 * Android glue for the nearby-devices permission used by Wi-Fi discovery.
 *
 * API 33+ requires the `NEARBY_WIFI_DEVICES` runtime grant (declared with
 * `neverForLocation`); API 29-32 needs no runtime permission. The permission
 * is only ever used for `NsdManager` discovery: manual address/PIN entry and
 * QR pairing never depend on it.
 */
object NearbyPermission {
    /** Requested on API 33+ only; a no-op on older supported versions. */
    @SuppressLint("InlinedApi") // String constant inlined at compile time; only requested behind the API guard.
    val PERMISSION: String = Manifest.permission.NEARBY_WIFI_DEVICES

    fun runtimePermissionApplicable(): Boolean =
        NearbyPermissionRules.applicable(Build.VERSION.SDK_INT)

    /** True when discovery is allowed by the runtime permission (or none is needed). */
    fun isGranted(context: Context): Boolean {
        if (!runtimePermissionApplicable()) return true
        return ContextCompat.checkSelfPermission(context, PERMISSION) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Whether Android would still show the system permission dialog. Requires
     * an Activity context; without one the answer is false (the permanently
     * denied recovery opens the system settings page instead).
     */
    fun shouldShowRationale(context: Context): Boolean {
        if (!runtimePermissionApplicable()) return false
        val activity = context.findActivity() ?: return false
        return ActivityCompat.shouldShowRequestPermissionRationale(activity, PERMISSION)
    }

    /** Opens this app's Android settings page so the permission can be turned on. */
    fun openAppSettings(context: Context) {
        val app = context.applicationContext
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            "package:${app.packageName}".toUri(),
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { app.startActivity(intent) }
    }
}
