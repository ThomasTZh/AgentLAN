package dev.agentlan.mobile.ui.connect

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import dev.agentlan.mobile.ui.theme.findActivity

/**
 * Android glue for the Android 17+ local-network access permission.
 *
 * API 37+ gates local-network sockets (HTTP, WebSocket and NsdManager/mDNS)
 * behind `ACCESS_LOCAL_NETWORK`. The app targets 37, so this permission is
 * requested explicitly before any local connection or discovery attempt. On
 * API 29-36 the permission does not exist and every check is a no-op.
 */
object LocalNetworkPermission {
    /** Requested on API 37+ only; a no-op on older supported versions. */
    @SuppressLint("InlinedApi") // String constant inlined at compile time; only requested behind the API guard.
    val PERMISSION: String = Manifest.permission.ACCESS_LOCAL_NETWORK

    fun runtimePermissionApplicable(): Boolean =
        LocalNetworkPermissionRules.applicable(Build.VERSION.SDK_INT)

    /** True when local-network traffic is allowed (granted, or no permission needed). */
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
        NearbyPermission.openAppSettings(context)
    }
}
