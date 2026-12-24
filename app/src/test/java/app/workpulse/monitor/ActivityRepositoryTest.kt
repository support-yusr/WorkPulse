package app.workpulse.monitor

import app.workpulse.monitor.SessionBuilder.ACTIVITY_PAUSED
import app.workpulse.monitor.SessionBuilder.ACTIVITY_RESUMED
import app.workpulse.testing.FakeDevice
import app.workpulse.testing.TestEnv
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ActivityRepositoryTest {
    private val zone = ZoneId.of("Asia/Qatar")
    private val day = ZonedDateTime.of(2026, 12, 24, 0, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val H = 3_600_000L
    private var now = day + 12 * H
    private val device = FakeDevice()
    private val db = TestEnv.db()
    private val settings = TestEnv.settings()
    private val repo = ActivityRepository(db, device, settings, clock = { now }, zone = { zone })

    @Before fun setUp() = runBlocking {
        settings.setMonitoring(true, now)
        device.events += RawEvent(day + 9 * H, ACTIVITY_RESUMED, "com.whatsapp", "Main")
        device.events += RawEvent(day + 9 * H + 600_000, ACTIVITY_PAUSED, "com.whatsapp", "Main")
        device.events += RawEvent(day + 10 * H, ACTIVITY_RESUMED, "com.launcher", "Home")
        device.events += RawEvent(day + 10 * H + 60_000, ACTIVITY_PAUSED, "com.launcher", "Home")
        device.events += RawEvent(day + 11 * H, ACTIVITY_RESUMED, "com.android.chrome", "Main")
        device.events += RawEvent(day + 11 * H + 300_000, ACTIVITY_PAUSED, "com.android.chrome", "Main")
    }

    @Test fun collectsTodayAndExcludesLauncher() = runBlocking {
        repo.collect()
        val rows = db.usage().dailyFor("2026-12-24").associateBy { it.packageName }
        assertEquals(setOf("com.whatsapp", "com.android.chrome"), rows.keys)
        assertEquals(600_000L, rows["com.whatsapp"]!!.foregroundMs)
        assertEquals(1, rows["com.whatsapp"]!!.sessions)
        assertEquals("Asia/Qatar", rows["com.whatsapp"]!!.timezone)
    }

    @Test fun collectingAgainNeverDoubleCounts() = runBlocking {
        repo.collect()
        now += 15 * 60_000
        repo.collect()
        repo.collect()
        assertEquals(3, db.usage().sessionsBetween(0, Long.MAX_VALUE).size)
        assertEquals(600_000L, db.usage().dailyFor("2026-12-24").first { it.packageName == "com.whatsapp" }.foregroundMs)
    }

    @Test fun concurrentPassesNeverDoubleCount() = runBlocking {
        listOf(async { repo.collect() }, async { repo.collect() }, async { repo.collect() }).awaitAll()
        assertEquals(3, db.usage().sessionsBetween(0, Long.MAX_VALUE).size)
    }

    @Test fun offMeansNothingIsRead() = runBlocking {
        settings.setMonitoring(false, now)
        assertEquals(ActivityRepository.CollectResult.Disabled, repo.collect())
        assertEquals(0, device.queries)
        assertTrue(db.usage().dailyFor("2026-12-24").isEmpty())
    }

    @Test fun withoutPermissionNothingIsRead() = runBlocking {
        device.permission = false
        assertEquals(ActivityRepository.CollectResult.NoPermission, repo.collect())
        assertEquals(0, device.queries)
    }

    @Test fun turningBackOnDoesNotBackfillTheOffPeriod() = runBlocking {
        repo.collect()
        repo.setMonitoring(false)
        device.events += RawEvent(now + 60_000, ACTIVITY_RESUMED, "com.instagram", "Main")
        device.events += RawEvent(now + 30 * 60_000, ACTIVITY_PAUSED, "com.instagram", "Main")
        now += H
        repo.setMonitoring(true)
        now += 10 * 60_000
        repo.collect()
        assertTrue(db.usage().dailyFor("2026-12-24").none { it.packageName == "com.instagram" })
    }

    @Test fun unchangedTotalsKeepSyncState() = runBlocking {
        repo.collect()
        val row = db.usage().dailyFor("2026-12-24").first()
        db.usage().markDailySynced(row.id, row.updatedAtMs, now)
        now += 60_000
        repo.recomputeDay(java.time.LocalDate.of(2026, 12, 24), zone)
        assertTrue(db.usage().pendingDaily(100).none { it.id == row.id })
    }

    @Test fun installUpdateUninstallAreTrackedWithoutDuplicates() = runBlocking {
        device.installed["com.a"] = PackageSnapshot("com.a", "A", 100, 100, "1.0")
        assertEquals(0, repo.reconcilePackages())                  // baseline: nothing reported
        device.installed["com.b"] = PackageSnapshot("com.b", "B", now, now, "1.0")
        device.installed["com.a"] = PackageSnapshot("com.a", "A", 100, now, "2.0")
        assertEquals(2, repo.reconcilePackages())
        device.installed.remove("com.b")
        repo.onPackageRemoved("com.b")                           // broadcast path: exact time
        assertEquals(0, repo.reconcilePackages())                  // reconciliation finds nothing new
        val types = db.events().pending(100).map { it.eventType to it.packageName }.toSet()
        assertEquals(setOf("installed" to "com.b", "updated" to "com.a", "uninstalled" to "com.b"), types)
        val uninstall = db.events().pending(100).first { it.eventType == "uninstalled" }
        assertEquals(false, uninstall.approximate)
        assertEquals("broadcast", uninstall.detectedBy)
    }

    @Test fun deletingLocalDataClearsEverything() = runBlocking {
        repo.collect()
        device.installed["com.a"] = PackageSnapshot("com.a", "A", 1, 1, "1")
        repo.reconcilePackages()
        repo.deleteLocalActivityData()
        assertTrue(db.usage().dailyFor("2026-12-24").isEmpty())
        assertTrue(db.usage().sessionsBetween(0, Long.MAX_VALUE).isEmpty())
        assertEquals(0, db.events().inventorySize())
    }
}
