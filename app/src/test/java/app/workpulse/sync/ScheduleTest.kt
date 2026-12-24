package app.workpulse.sync

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class ScheduleTest {
    private val doha = ZoneId.of("Asia/Qatar")

    @Test fun laterToday() {
        val (delay, date) = Schedule.nextReport(ZonedDateTime.of(2026, 12, 24, 22, 0, 0, 0, doha), 23, 30)
        assertEquals(90 * 60_000L, delay)
        assertEquals(LocalDate.of(2026, 12, 24), date)
    }

    @Test fun afterTimeGoesToTomorrow() {
        val (delay, date) = Schedule.nextReport(ZonedDateTime.of(2026, 12, 24, 23, 45, 0, 0, doha), 23, 30)
        assertEquals((23 * 60 + 45) * 60_000L, delay)
        assertEquals(LocalDate.of(2026, 12, 25), date)
    }

    @Test fun dstNightIsOneHourShorter() {
        val paris = ZoneId.of("Europe/Paris")
        val (delay, _) = Schedule.nextReport(ZonedDateTime.of(2026, 3, 28, 23, 30, 0, 0, paris), 23, 30)
        assertEquals(23 * 3_600_000L, delay)
    }
}
