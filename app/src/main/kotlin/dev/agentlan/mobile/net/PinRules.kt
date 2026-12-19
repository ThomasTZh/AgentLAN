package dev.agentlan.mobile.net

/**
 * AgentLAN host PIN rules from the protocol: exactly six decimal digits;
 * leading zeros are significant; JSON numbers are not accepted on the wire.
 * The PIN is never logged; [masked] is the only safe diagnostic form.
 */
object PinRules {
    const val LENGTH = 6

    /** Six digits or null. Spaces and dashes typed by the user are tolerated. */
    fun normalize(raw: String): String? {
        val digits = raw.filterNot { it == ' ' || it == '\t' || it == '-' }
        if (digits.length != LENGTH) return null
        if (!digits.all { it in '0'..'9' }) return null
        return digits
    }

    /** User-facing error, or null when the PIN can be submitted. */
    fun validate(raw: String): String? {
        val digits = raw.filterNot { it == ' ' || it == '\t' || it == '-' }
        if (digits.isEmpty()) return "Enter the 6-digit PIN."
        if (raw.any { it.isISOControl() }) return "The PIN contains unsupported characters."
        if (!digits.all { it in '0'..'9' }) return "The PIN is six digits."
        if (digits.length != LENGTH) return "The PIN is six digits."
        return null
    }

    /** Display form: "123 456" for a complete PIN, otherwise the raw input. */
    fun format(raw: String): String {
        val digits = raw.filter { it.isDigit() }
        if (digits.length != LENGTH) return raw
        return "${digits.substring(0, 3)} ${digits.substring(3)}"
    }

    /** Never log a PIN; this form is safe for diagnostics. */
    fun masked(raw: String): String = if (raw.isBlank()) "" else "•".repeat(LENGTH)

    /**
     * Display mask for the PIN field: digits become bullets, the layout
     * (including any group space) is preserved so the caret does not jump while
     * typing.
     */
    fun maskDisplay(text: String): String = buildString(text.length) {
        for (char in text) append(if (char.isDigit()) '\u2022' else char)
    }
}
