package com.zmail.feature.inbox

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class InboxDateFormatterTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = ZonedDateTime.of(2026, 12, 19, 15, 30, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun formatTodayShowsHourMinute() {
        val ts = ZonedDateTime.of(2026, 12, 19, 9, 5, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals("09:05", InboxDateFormatter.formatMessageTime(ts, now, zone))
    }

    @Test
    fun formatYesterdayShowsPrefixAndTime() {
        val ts = ZonedDateTime.of(2026, 12, 18, 22, 41, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals("昨天 22:41", InboxDateFormatter.formatMessageTime(ts, now, zone))
    }

    @Test
    fun formatSameYearShowsMonthDay() {
        val ts = ZonedDateTime.of(2026, 3, 7, 10, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals("03/07", InboxDateFormatter.formatMessageTime(ts, now, zone))
    }

    @Test
    fun formatPreviousYearShowsFullDate() {
        val ts = ZonedDateTime.of(2025, 11, 20, 8, 15, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals("2025/11/20", InboxDateFormatter.formatMessageTime(ts, now, zone))
    }

    @Test
    fun formatNonPositiveReturnsEmpty() {
        assertEquals("", InboxDateFormatter.formatMessageTime(0L, now, zone))
        assertEquals("", InboxDateFormatter.formatMessageTime(-100L, now, zone))
    }
}
