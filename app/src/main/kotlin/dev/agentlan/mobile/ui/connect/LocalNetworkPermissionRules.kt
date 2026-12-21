package dev.agentlan.mobile.ui.connect

/**
 * Android 17+ (API 37+) local-network access permission states for the Connect
 * screen and the Settings section.
 *
 * Android 17 blocks local-network sockets (including AgentLAN's HTTP,
 * WebSocket and mDNS traffic) unless the app holds ACCESS_LOCAL_NETWORK. The
 * app targets 37, so the permission is explicitly requested at runtime before
 * nearby-devices discovery and any connection attempt. API 29-36 has no such
 * permission and is never prompted.
 */
enum class LocalNetworkPermissionStatus {
    GRANTED,
    NOT_APPLICABLE,
    /** Not requested yet; the first-run rationale has not been shown. */
    NOT_REQUESTED,
    /** Rationale shown (`Not now`); the system dialog has not been launched. */
    DISMISSED,
    /** Requested and denied; Android can still show the system dialog. */
    DENIED_CAN_ASK,
    /** Requested and denied; only the system settings page can turn it on. */
    DENIED_PERMANENTLY,
}

/** Action offered by the Settings > Local network section. */
enum class LocalNetworkSettingsAction { NONE, ALLOW, OPEN_SETTINGS }

/** Permission state and derived UI flags for the Connect screen. */
data class LocalNetworkPermissionView(
    val status: LocalNetworkPermissionStatus = LocalNetworkPermissionStatus.NOT_APPLICABLE,
    val showRationale: Boolean = false,
    val showDeniedBanner: Boolean = false,
    val showPermanentlyDeniedBanner: Boolean = false,
    /** True only when local-network traffic is allowed (granted or not applicable). */
    val allowed: Boolean = true,
)

/**
 * Pure local-network permission rules and copy. No Android types, so every
 * first-run, dismissed, denied and permanently-denied state is covered by JVM
 * tests and shared by the Connect screen, the Settings section and the tests.
 */
object LocalNetworkPermissionRules {
    /** First Android version where local-network sockets need a runtime grant. */
    const val RUNTIME_PERMISSION_MIN_API = 37

    const val RATIONALE_TITLE = "Allow local network access"
    const val RATIONALE_BODY =
        "Android 17 blocks apps from connecting to devices on your Wi-Fi until local network access is " +
            "allowed. AgentLAN needs it to connect to your AgentLAN hosts on this network. It does not " +
            "track your location or send your information off this network."
    const val RATIONALE_ALLOW = "Allow"
    const val RATIONALE_NOT_NOW = "Not now"

    const val DENIED_BANNER =
        "Local network access is off. Allow it to connect to AgentLAN hosts on your Wi-Fi."
    const val DENIED_ACTION = "Allow local network"
    const val PERMANENTLY_DENIED_BANNER =
        "Local network access is off. Turn it on in Android settings to connect to AgentLAN hosts on your Wi-Fi."
    const val PERMANENTLY_DENIED_ACTION = "Open settings"

    const val SETTINGS_STATUS_ALLOWED = "Local network access is allowed."
    const val SETTINGS_STATUS_OFF = "Local network access is off."
    const val SETTINGS_STATUS_NOT_APPLICABLE = "No local-network permission is needed on this Android version."
    const val SETTINGS_DESCRIPTION =
        "Android 17 requires local network access to connect to AgentLAN hosts on your Wi-Fi. " +
            "AgentLAN never sends your information off this network."

    /** Clear fallback when a connection is attempted without the Android 17 grant. */
    const val CONNECT_BLOCKED_MESSAGE =
        "Local network access is off. Allow local network access in AgentLAN to connect to hosts on your Wi-Fi."

    fun applicable(sdkInt: Int): Boolean = sdkInt >= RUNTIME_PERMISSION_MIN_API

    /**
     * Resolves the permission state from the Android facts and the two
     * persisted flags (`promptSeen`, `requested`).
     */
    fun view(
        sdkInt: Int,
        granted: Boolean,
        shouldShowRationale: Boolean,
        promptSeen: Boolean,
        requested: Boolean,
    ): LocalNetworkPermissionView {
        if (!applicable(sdkInt)) {
            return LocalNetworkPermissionView(
                status = LocalNetworkPermissionStatus.NOT_APPLICABLE,
                allowed = true,
            )
        }
        if (granted) {
            return LocalNetworkPermissionView(
                status = LocalNetworkPermissionStatus.GRANTED,
                allowed = true,
            )
        }
        if (requested) {
            return if (shouldShowRationale) {
                LocalNetworkPermissionView(
                    status = LocalNetworkPermissionStatus.DENIED_CAN_ASK,
                    showDeniedBanner = true,
                    allowed = false,
                )
            } else {
                LocalNetworkPermissionView(
                    status = LocalNetworkPermissionStatus.DENIED_PERMANENTLY,
                    showPermanentlyDeniedBanner = true,
                    allowed = false,
                )
            }
        }
        return if (promptSeen) {
            // Not now / dismissed: keep the inline guidance visible so the
            // required permission is discoverable from the Connect screen.
            LocalNetworkPermissionView(
                status = LocalNetworkPermissionStatus.DISMISSED,
                showDeniedBanner = true,
                allowed = false,
            )
        } else {
            LocalNetworkPermissionView(
                status = LocalNetworkPermissionStatus.NOT_REQUESTED,
                showRationale = true,
                allowed = false,
            )
        }
    }

    /** Action offered by the Settings > Local network section. */
    fun settingsAction(status: LocalNetworkPermissionStatus): LocalNetworkSettingsAction = when (status) {
        LocalNetworkPermissionStatus.GRANTED,
        LocalNetworkPermissionStatus.NOT_APPLICABLE,
        -> LocalNetworkSettingsAction.NONE

        LocalNetworkPermissionStatus.DENIED_PERMANENTLY -> LocalNetworkSettingsAction.OPEN_SETTINGS

        LocalNetworkPermissionStatus.NOT_REQUESTED,
        LocalNetworkPermissionStatus.DISMISSED,
        LocalNetworkPermissionStatus.DENIED_CAN_ASK,
        -> LocalNetworkSettingsAction.ALLOW
    }

    fun statusText(status: LocalNetworkPermissionStatus): String = when (status) {
        LocalNetworkPermissionStatus.GRANTED -> SETTINGS_STATUS_ALLOWED
        LocalNetworkPermissionStatus.NOT_APPLICABLE -> SETTINGS_STATUS_NOT_APPLICABLE
        else -> SETTINGS_STATUS_OFF
    }
}
