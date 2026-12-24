package app.workpulse.monitor

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class DayAppStat(
    val foregroundMs: Long,
    val sessions: Int,
    val firstStartMs: Long,
    val lastEndMs: Long,
)

/**
 * Per-day, per-app totals in a given time zone. A session crossing midnight is split at local midnight
 * (DST-safe: days are 23 or 25 hours when the clocks change) and counts as a session on each day it touches.
 */
object DailyAggregator {
    const val MAX_DAY_MS = 86_400_000L

    fun startOfDay(date: LocalDate, zone: ZoneId): Long = date.atStartOfDay(zone).toInstant().toEpochMilli()

    fun dateOf(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    fun aggregate(
        sessions: List<Session>,
        zone: ZoneId,
        excluded: Set<String> = emptySet(),
    ): Map<LocalDate, Map<String, DayAppStat>> {
        val result = HashMap<LocalDate, HashMap<String, DayAppStat>>()
        for (s in sessions) {
            if (s.packageName in excluded || s.endMs <= s.startMs) continue
            var pieceStart = s.startMs
            var day = dateOf(pieceStart, zone)
            while (pieceStart < s.endMs) {
                val nextMidnight = startOfDay(day.plusDays(1), zone)
                val pieceEnd = minOf(s.endMs, nextMidnight)
                if (pieceEnd > pieceStart) {
                    val byApp = result.getOrPut(day) { HashMap() }
                    val prev = byApp[s.packageName]
                    byApp[s.packageName] = if (prev == null) {
                        DayAppStat(pieceEnd - pieceStart, 1, pieceStart, pieceEnd)
                    } else {
                        DayAppStat(
                            foregroundMs = (prev.foregroundMs + pieceEnd - pieceStart).coerceAtMost(MAX_DAY_MS),
                            sessions = prev.sessions + 1,
                            firstStartMs = minOf(prev.firstStartMs, pieceStart),
                            lastEndMs = maxOf(prev.lastEndMs, pieceEnd),
                        )
                    }
                }
                pieceStart = pieceEnd
                day = day.plusDays(1)
            }
        }
        return result
    }
}
