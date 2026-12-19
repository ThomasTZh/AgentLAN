package dev.agentlan.mobile.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Device-local "Work details" setting (spec 3.5.6 / 3.7). The wire values are
 * the persisted and test-tag ids; the labels match DSH and are shown in the
 * Settings selector and picker sheet.
 */
@Serializable
enum class WorkDetailsMode(val wire: String, val label: String) {
    @SerialName("compact")
    COMPACT("compact", "Compact"),

    @SerialName("standard")
    STANDARD("standard", "Standard"),

    @SerialName("detailed")
    DETAILED("detailed", "Detailed"),

    @SerialName("verbose")
    VERBOSE("verbose", "Verbose"),
    ;

    companion object {
        val default: WorkDetailsMode = DETAILED

        fun fromWire(wire: String?): WorkDetailsMode =
            entries.firstOrNull { it.wire == wire } ?: default
    }
}

/** Device-local "When to Collapse Work Details" setting (spec 3.5.6 / 3.7). */
@Serializable
enum class CollapseTiming(val wire: String, val label: String) {
    @SerialName("completion")
    ON_COMPLETION("completion", "On completion"),

    @SerialName("next-input")
    ON_NEXT_MESSAGE("next-input", "On next message"),
    ;

    companion object {
        val default: CollapseTiming = ON_COMPLETION

        fun fromWire(wire: String?): CollapseTiming =
            entries.firstOrNull { it.wire == wire } ?: default
    }
}
