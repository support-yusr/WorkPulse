package app.workpulse.monitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class DailyAggregatorTest {
    private val doha = ZoneId.of("Asia/Qatar")
    private fun at(zone: ZoneId, y: Int, m: Int, d: Int, h: Int, min: Int = 0) =
        ZonedDateTime.of(y, m, d, h, min, 0, 0, zone).toInstant().toEpochMilli()

    @Test fun splitsAtMidnight() {
        val s = Session("a", at(doha, 2026, 12, 23, 23, 30), at(doha, 2026, 12, 24, 0, 45))
        val r = DailyAggregator.aggregate(listOf(s), doha)
        assertEquals(30 * 60_000L, r[LocalDate.of(2026, 12, 23)]!!["a"]!!.foregroundMs)
        assertEquals(45 * 60_000L, r[LocalDate.of(2026, 12, 24)]!!["a"]!!.foregroundMs)
        assertEquals(1, r[LocalDate.of(2026, 12, 24)]!!["a"]!!.sessions)
    }

    @Test fun sumsSessionsAndTracksFirstAndLast() {
        val a = Session("a", at(doha, 2026, 12, 24, 9), at(doha, 2026, 12, 24, 9, 10))
        val b = Session("a", at(doha, 2026, 12, 24, 14), at(doha, 2026, 12, 24, 14, 5))
        val st = DailyAggregator.aggregate(listOf(b, a), doha)[LocalDate.of(2026, 12, 24)]!!["a"]!!
        assertEquals(15 * 60_000L, st.foregroundMs)
        assertEquals(2, st.sessions)
        assertEquals(a.startMs, st.firstStartMs)
        assertEquals(b.endMs, st.lastEndMs)
    }

    @Test fun excludesLauncher() {
        val s = Session("launcher", at(doha, 2026, 12, 24, 9), at(doha, 2026, 12, 24, 10))
        assertNull(DailyAggregator.aggregate(listOf(s), doha, setOf("launcher"))[LocalDate.of(2026, 12, 24)])
    }

    @Test fun dstShortDayIsHandled() {
        // Paris springs forward on 29 Mar 2026: that day has 23 hours.
        val paris = ZoneId.of("Europe/Paris")
        val s = Session("a", at(paris, 2026, 3, 28, 23), at(paris, 2026, 3, 30, 1))
        val r = DailyAggregator.aggregate(listOf(s), paris)
        assertEquals(1 * 3_600_000L, r[LocalDate.of(2026, 3, 28)]!!["a"]!!.foregroundMs)
        assertEquals(23 * 3_600_000L, r[LocalDate.of(2026, 3, 29)]!!["a"]!!.foregroundMs)
        assertEquals(1 * 3_600_000L, r[LocalDate.of(2026, 3, 30)]!!["a"]!!.foregroundMs)
    }

    @Test fun sameInstantsBucketDifferentlyInAnotherZone() {
        // 22:30-23:30 in Doha is 20:30-21:30 in Algiers on the same date, but 03:30-04:30 next day in Singapore.
        val s = Session("a", at(doha, 2026, 12, 24, 22, 30), at(doha, 2026, 12, 24, 23, 30))
        assertEquals(setOf(LocalDate.of(2026, 12, 24)), DailyAggregator.aggregate(listOf(s), ZoneId.of("Africa/Algiers")).keys)
        assertEquals(setOf(LocalDate.of(2026, 12, 25)), DailyAggregator.aggregate(listOf(s), ZoneId.of("Asia/Singapore")).keys)
    }
}
