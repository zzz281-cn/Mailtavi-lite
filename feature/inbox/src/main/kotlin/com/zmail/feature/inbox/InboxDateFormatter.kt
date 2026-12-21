package com.zmail.feature.inbox

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object InboxDateFormatter {
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
    private val monthDayFmt = DateTimeFormatter.ofPattern("MM/dd", Locale.ROOT)
    private val fullDateFmt = DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.ROOT)

    fun formatMessageTime(
        epochMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault()
    ): String {
        if (epochMs <= 0L) return ""
        val nowZdt = Instant.ofEpochMilli(nowMs).atZone(zone)
        val msgZdt = Instant.ofEpochMilli(epochMs).atZone(zone)
        val nowDate = nowZdt.toLocalDate()
        val msgDate = msgZdt.toLocalDate()
        return when {
            msgDate == nowDate -> timeFmt.format(msgZdt)
            msgDate == nowDate.minusDays(1) -> "昨天 ${timeFmt.format(msgZdt)}"
            msgDate.year == nowDate.year && !msgDate.isAfter(nowDate) -> monthDayFmt.format(msgZdt)
            else -> fullDateFmt.format(msgZdt)
        }
    }
}
