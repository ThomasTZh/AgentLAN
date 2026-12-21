package dev.agentlan.mobile.ui.connect

/**
 * Android runtime states of the nearby-devices permission that drive the
 * Connect screen and the Settings section.
 *
 * API 33+ gates Wi-Fi discovery (`NsdManager`) behind `NEARBY_WIFI_DEVICES`;
 * API 29-32 needs no runtime permission. Android 17+ additionally requires
 * `ACCESS_LOCAL_NETWORK` for local-network sockets and discovery; that
 * permission has its own first-run flow in [LocalNetworkPermissionRules] and
 * is requested before this nearby-devices flow.
 */
enum class NearbyPermissionStatus {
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

/** What tapping the discovery button does in the current permission state. */
enum class NearbySearchAction {
    START_DISCOVERY,
    SHOW_RATIONALE,
    REQUEST_PERMISSION,
    OPEN_SETTINGS,
}

/** Action offered by the Settings > Nearby devices section. */
enum class NearbySettingsAction { NONE, ALLOW, OPEN_SETTINGS }

/** Permission state and derived UI flags for the Connect screen. */
data class NearbyPermissionView(
    val status: NearbyPermissionStatus = NearbyPermissionStatus.NOT_APPLICABLE,
    val showRationale: Boolean = false,
    val showDeniedBanner: Boolean = false,
    val showPermanentlyDeniedBanner: Boolean = false,
    val discoveryAllowed: Boolean = true,
)

/**
 * Pure nearby-devices permission rules and exact v1.1 copy. No Android types,
 * so every state in the first-run/denied/permanently-denied/not-applicable
 * table is covered by JVM tests and shared by the Connect screen, the Settings
 * section and the tests.
 */
object NearbyPermissionRules {
    /** First Android version where nearby Wi-Fi discovery needs a runtime grant. */
    const val RUNTIME_PERMISSION_MIN_API = 33

    // Exact copy from docs/v1.1-interaction-spec.md section 4.4.
    const val RATIONALE_TITLE = "Allow nearby devices"
    const val RATIONALE_BODY =
        "AgentLAN uses nearby devices to find AgentLAN hosts on the same Wi-Fi. " +
            "It does not track your location and sends nothing off this network."
    const val RATIONALE_ALLOW = "Allow"
    const val RATIONALE_NOT_NOW = "Not now"

    const val DISCOVERY_IDLE = "Find hosts on Wi-Fi"
    const val DISCOVERY_SEARCHING = "Searching this Wi-Fi…"
    const val DISCOVERY_SEARCH_AGAIN = "Search again"
    const val EMPTY_RESULT =
        "No AgentLAN host answered on this Wi-Fi. Check that the host is running and the phone is on the same network."

    const val DENIED_BANNER = "Nearby devices permission is off. Allow it to find hosts automatically."
    const val DENIED_ACTION = "Allow nearby devices"
    const val PERMANENTLY_DENIED_BANNER =
        "Nearby devices permission is off. Turn it on in Android settings to find hosts automatically."
    const val PERMANENTLY_DENIED_ACTION = "Open settings"

    const val SETTINGS_STATUS_ALLOWED = "Nearby devices permission is allowed."
    const val SETTINGS_STATUS_OFF = "Nearby devices permission is off."
    const val SETTINGS_STATUS_NOT_APPLICABLE = "No nearby-devices permission is needed on this Android version."
    const val SETTINGS_DESCRIPTION =
        "Finding hosts on Wi-Fi needs nearby devices. AgentLAN never uses your location."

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
    ): NearbyPermissionView {
        if (!applicable(sdkInt)) {
            return NearbyPermissionView(status = NearbyPermissionStatus.NOT_APPLICABLE, discoveryAllowed = true)
        }
        if (granted) {
            return NearbyPermissionView(status = NearbyPermissionStatus.GRANTED, discoveryAllowed = true)
        }
        if (requested) {
            return if (shouldShowRationale) {
                NearbyPermissionView(
                    status = NearbyPermissionStatus.DENIED_CAN_ASK,
                    showDeniedBanner = true,
                    discoveryAllowed = false,
                )
            } else {
                NearbyPermissionView(
                    status = NearbyPermissionStatus.DENIED_PERMANENTLY,
                    showPermanentlyDeniedBanner = true,
                    discoveryAllowed = false,
                )
            }
        }
        return if (promptSeen) {
            NearbyPermissionView(status = NearbyPermissionStatus.DISMISSED, discoveryAllowed = false)
        } else {
            NearbyPermissionView(
                status = NearbyPermissionStatus.NOT_REQUESTED,
                showRationale = true,
                discoveryAllowed = false,
            )
        }
    }

    /** What a tap on `Find hosts on Wi-Fi` does for [view]. */
    fun searchAction(view: NearbyPermissionView): NearbySearchAction = when (view.status) {
        NearbyPermissionStatus.GRANTED, NearbyPermissionStatus.NOT_APPLICABLE -> NearbySearchAction.START_DISCOVERY
        NearbyPermissionStatus.NOT_REQUESTED -> NearbySearchAction.SHOW_RATIONALE
        NearbyPermissionStatus.DISMISSED, NearbyPermissionStatus.DENIED_CAN_ASK -> NearbySearchAction.REQUEST_PERMISSION
        NearbyPermissionStatus.DENIED_PERMANENTLY -> NearbySearchAction.OPEN_SETTINGS
    }

    /**
     * Action of the inline denied banner: the can-ask banner re-shows the
     * rationale before the system request; the permanently-denied banner opens
     * the app's Android settings page. Null when no banner is shown.
     */
    fun bannerAction(view: NearbyPermissionView): NearbySearchAction? = when {
        view.showDeniedBanner -> NearbySearchAction.SHOW_RATIONALE
        view.showPermanentlyDeniedBanner -> NearbySearchAction.OPEN_SETTINGS
        else -> null
    }

    /** Action offered by the Settings > Nearby devices section. */
    fun settingsAction(status: NearbyPermissionStatus): NearbySettingsAction = when (status) {
        NearbyPermissionStatus.GRANTED, NearbyPermissionStatus.NOT_APPLICABLE -> NearbySettingsAction.NONE
        NearbyPermissionStatus.DENIED_PERMANENTLY -> NearbySettingsAction.OPEN_SETTINGS
        NearbyPermissionStatus.NOT_REQUESTED,
        NearbyPermissionStatus.DISMISSED,
        NearbyPermissionStatus.DENIED_CAN_ASK,
        -> NearbySettingsAction.ALLOW
    }

    fun statusText(status: NearbyPermissionStatus): String = when (status) {
        NearbyPermissionStatus.GRANTED -> SETTINGS_STATUS_ALLOWED
        NearbyPermissionStatus.NOT_APPLICABLE -> SETTINGS_STATUS_NOT_APPLICABLE
        else -> SETTINGS_STATUS_OFF
    }

    /**
     * Auto-discovery starts when the Connect screen is active, permission is
     * allowed (granted or not applicable), no scan is already running, the
     * screen is not covered by a modal/rationale/system request and this
     * Connect entry has not auto-started yet. Manual Search always starts.
     */
    fun shouldAutoStartDiscovery(
        view: NearbyPermissionView,
        alreadyStarted: Boolean,
        discovering: Boolean,
        modalOpen: Boolean,
        requestInFlight: Boolean,
        busy: Boolean = false,
    ): Boolean =
        view.discoveryAllowed &&
            !view.showRationale &&
            !alreadyStarted &&
            !discovering &&
            !modalOpen &&
            !requestInFlight &&
            !busy
}
