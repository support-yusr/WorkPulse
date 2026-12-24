package app.workpulse.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit

object Format {
    fun duration(ms: Long): String {
        val totalMin = ms / 60_000
        val h = totalMin / 60
        val m = totalMin % 60
        return when {
            h > 0 -> "${h}h ${m}m"
            m > 0 -> "${m}m"
            ms > 0 -> "<1m"
            else -> "0m"
        }
    }

    private val timeFmt = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
    private val dateFmt = DateTimeFormatter.ofPattern("EEE d MMM")
    private val dateTimeFmt = DateTimeFormatter.ofPattern("d MMM, HH:mm")

    fun time(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(ms).atZone(zone).format(timeFmt)

    fun dateTime(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(ms).atZone(zone).format(dateTimeFmt)

    fun day(date: LocalDate): String = date.format(dateFmt)

    fun relativeDay(iso: String?, today: LocalDate = LocalDate.now()): String? {
        val d = iso?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
        val days = ChronoUnit.DAYS.between(d, today)
        return when {
            days == 0L -> "Today"
            days == 1L -> "Yesterday"
            days in 2..13 -> "$days days ago"
            days < 0 -> "Upcoming ${d.format(dateFmt)}"
            else -> d.format(dateFmt)
        }
    }

    fun daysUntil(iso: String?, today: LocalDate = LocalDate.now()): Long? =
        iso?.let { runCatching { ChronoUnit.DAYS.between(today, LocalDate.parse(it)) }.getOrNull() }

    fun label(value: String?): String? = value?.replace('_', ' ')?.replaceFirstChar { it.uppercase() }
}
