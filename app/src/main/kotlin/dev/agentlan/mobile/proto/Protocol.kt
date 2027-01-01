package dev.agentlan.mobile.proto

/**
 * Frozen AgentLAN v1 protocol constants (docs/host-protocol.md).
 */
object Protocol {
    const val VERSION = 1
    const val SERVICE_TYPE = "_agentlan._tcp."
    const val COOKIE_NAME = "agentlan_session"
    const val INFO_PATH = "/agentlan/v1/info"
    const val LOGIN_PATH = "/agentlan/v1/login"
    const val LOGOUT_PATH = "/agentlan/v1/logout"
    const val UPLOAD_PATH = "/agentlan/v1/upload"
    const val DOWNLOAD_PATH = "/agentlan/v1/download"
    const val WS_PATH = "/agentlan/v1/ws"
    const val PIN_LENGTH = 6
    const val MAX_NAME = 128
    const val MAX_UPLOAD_FILES = 4
    const val MAX_UPLOAD_FILE_BYTES = 26_214_400L

    val HARNESS_PATTERN = Regex("^[a-z0-9][a-z0-9-]{0,31}$")
    val PIN_PATTERN = Regex("^[0-9]{6}$")

    /** Harnesses this app knows how to chat with. Unknown harnesses show "not supported yet". */
    val SUPPORTED_HARNESSES: Set<String> = linkedSetOf("dsh", "pi")

    val ERROR_CODES: Set<String> = linkedSetOf(
        "unauthorized",
        "not-supported",
        "not-found",
        "busy",
        "bad-request",
        "interaction-closed",
        "workspace-invalid",
        "upload-failed",
    )

    val CAPABILITY_KEYS: List<String> = listOf(
        "rename", "delete", "pin", "archive", "search", "create", "browse",
        "modelPicker", "thinkingPicker", "images", "files", "editMessage",
        "retryMessage", "stop", "interactions", "alerts", "deliveryTicks", "liveFollow",
        "sandboxPolicy", "agentUpdates", "fileDownload", "questionCustomAnswers",
        "autocomplete", "hostCommands", "agentTeams", "queue", "steer",
    )

    val COMMANDS: List<String> = listOf(
        "sessions.list", "sessions.search", "sessions.create", "sessions.open",
        "sessions.rename", "sessions.delete", "sessions.archive", "sessions.pin",
        "session.prompt", "session.stop", "session.setModel", "session.setThinking",
        "session.autocomplete",
        "workspace.list", "workspace.browse", "interactions.answer", "alerts.watch",
        "session.command",
    )

    fun isSupportedHarness(id: String?): Boolean = id != null && id in SUPPORTED_HARNESSES

    /** Human label for a harness; never used to gate features, only for display. */
    fun harnessLabel(id: String?): String = when (id) {
        "dsh" -> "DSH"
        "pi" -> "Pi"
        null, "" -> "Unknown"
        else -> id
    }

    /** Message shown for a harness this client does not know. */
    fun unsupportedHarnessMessage(harness: String, name: String? = null): String {
        val shown = harness.ifBlank { "unknown" }
        val label = name?.takeIf { it.isNotBlank() }?.let { "\"$it\" " }.orEmpty()
        return "Not supported yet: host ${label}runs the \"$shown\" harness. " +
            "AgentLAN v1 supports DSH and Pi."
    }

    fun protocolMismatchMessage(protocol: Int): String =
        "Not supported yet: this host speaks AgentLAN protocol $protocol; this app supports version $VERSION."
}
