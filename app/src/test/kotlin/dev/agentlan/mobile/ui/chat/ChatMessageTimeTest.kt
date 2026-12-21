package dev.agentlan.mobile.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Pure tests for the DSH-web-like message clock:
 * - same local calendar day -> HH:mm (24-hour, zero-padded);
 * - same local year, another day -> M/d HH:mm;
 * - another local year -> y-M-d HH:mm;
 * - a missing timestamp (0/negative) is absent, never invented;
 * - local calendar boundaries use the supplied zone, not UTC assumptions.
 */
class ChatMessageTimeTest {

    private val utc = ZoneId.of("UTC")
    private val newYork = ZoneId.of("America/New_York")

    private fun at(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
        zone: ZoneId = utc,
    ): Long = ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone)
        .toInstant()
        .toEpochMilli()

    @Test
    fun sameLocalCalendarDayUsesZeroPadded24HourClock() {
        val now = at(2026, 12, 21, 18, 30)
        assertEquals("09:05", ChatMessageTime.format(at(2026, 12, 21, 9, 5), now, utc))
        assertEquals("00:00", ChatMessageTime.format(at(2026, 12, 21, 0, 0), now, utc))
        assertEquals("23:59", ChatMessageTime.format(at(2026, 12, 21, 23, 59), now, utc))
        assertEquals("18:30", ChatMessageTime.format(now, now, utc))
    }

    @Test
    fun earlierInTheSameYearUsesMonthSlashDayThenClock() {
        val now = at(2026, 12, 21, 18, 30)
        assertEquals("1/5 08:03", ChatMessageTime.format(at(2026, 1, 5, 8, 3), now, utc))
        assertEquals("3/5 14:07", ChatMessageTime.format(at(2026, 3, 5, 14, 7), now, utc))
        assertEquals("12/20 14:05", ChatMessageTime.format(at(2026, 12, 20, 14, 5), now, utc))
    }

    @Test
    fun anotherYearUsesYearMonthDayThenClock() {
        val now = at(2026, 12, 21, 18, 30)
        assertEquals("2025-1-5 08:03", ChatMessageTime.format(at(2025, 1, 5, 8, 3), now, utc))
        assertEquals("2025-12-31 23:59", ChatMessageTime.format(at(2025, 12, 31, 23, 59), now, utc))
        assertEquals("2024-3-5 14:07", ChatMessageTime.format(at(2024, 3, 5, 14, 7), now, utc))
    }

    @Test
    fun yearBoundaryUsesTheOtherYearTemplateInsteadOfClockOnly() {
        val newYear = at(2026, 1, 1, 0, 5)
        assertEquals("2025-12-31 23:59", ChatMessageTime.format(at(2025, 12, 31, 23, 59), newYear, utc))
        assertEquals("00:01", ChatMessageTime.format(at(2026, 1, 1, 0, 1), newYear, utc))
    }

    @Test
    fun calendarDayAndYearCutUseTheSuppliedLocalZone() {
        // 23:30 UTC on Dec 21 is 18:30 in New York; the same real instant is
        // 08:30 on Dec 22 in Tokyo.
        val now = at(2026, 12, 22, 1, 0)
        val message = at(2026, 12, 21, 23, 30)
        assertEquals("12/21 23:30", ChatMessageTime.format(message, now, utc))
        // In New York both instants are Dec 21 evening; in Tokyo both are
        // Dec 22 morning, so each zone gets only the clock.
        assertEquals("18:30", ChatMessageTime.format(message, now, newYork))
        assertEquals("08:30", ChatMessageTime.format(message, now, ZoneId.of("Asia/Tokyo")))
    }

    @Test
    fun missingOrNegativeTimestampsAreAbsentAndNeverInvented() {
        val now = at(2026, 12, 21, 18, 30)
        assertNull(ChatMessageTime.format(0L, now, utc))
        assertNull(ChatMessageTime.format(-1L, now, utc))
    }
}
