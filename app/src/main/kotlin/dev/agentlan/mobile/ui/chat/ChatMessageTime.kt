package dev.agentlan.mobile.ui.chat

import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/**
 * DSH web's compact local message clock for the chat action-row time.
 *
 * Matches DSH web's `formatMessageClock` with the English clock templates:
 * - same local calendar day -> `HH:mm` (24-hour, zero-padded);
 * - same local year, another day -> `M/d HH:mm` (for example `12/21 14:05`);
 * - another local year -> `y-M-d HH:mm` (for example `2025-12-21 14:05`).
 *
 * The time comes only from the message's real `createdAt` epoch milliseconds.
 * A missing timestamp (0 or negative) returns null so the row omits the clock
 * rather than inventing one. [nowMs] and [zone] are injectable for pure tests.
 */
object ChatMessageTime {
    fun format(
        epochMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): String? {
        if (epochMs <= 0L) return null
        val message = Instant.ofEpochMilli(epochMs).atZone(zone)
        val now = Instant.ofEpochMilli(nowMs).atZone(zone)
        val clock = String.format(Locale.ROOT, "%02d:%02d", message.hour, message.minute)
        return when {
            message.year == now.year &&
                message.monthValue == now.monthValue &&
                message.dayOfMonth == now.dayOfMonth -> clock

            message.year == now.year -> "${message.monthValue}/${message.dayOfMonth} $clock"

            else -> "${message.year}-${message.monthValue}-${message.dayOfMonth} $clock"
        }
    }
}
