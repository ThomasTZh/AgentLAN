package dev.agentlan.mobile.discovery

/**
 * User-facing text for an NsdManager discovery start failure. The known
 * failure codes get clear mapped messages; any other code is included in the
 * text as `(code N)` so the Connect error line carries it for a bug report.
 * The numeric code is also recorded by [DiscoveryDiagnostics]. Pure JVM.
 */
object DiscoveryErrors {
    // Values from android.net.nsd.NsdManager (kept here so the mapping is
    // unit-tested without Android types).
    const val FAILURE_INTERNAL_ERROR = 0
    const val FAILURE_ALREADY_ACTIVE = 3
    const val FAILURE_MAX_LIMIT = 4

    fun startFailure(code: Int): String = when (code) {
        FAILURE_INTERNAL_ERROR -> "Wi-Fi discovery failed. Check that Wi-Fi is on and try again."
        FAILURE_ALREADY_ACTIVE -> "Wi-Fi discovery is already running."
        FAILURE_MAX_LIMIT -> "Too many discovery requests are open. Try again in a moment."
        else -> "Wi-Fi discovery could not start (code $code)."
    }
}
