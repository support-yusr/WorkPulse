package app.workpulse.monitor

import androidx.room.withTransaction
import app.workpulse.core.Ids
import app.workpulse.core.SettingsStore
import app.workpulse.data.db.AppDatabase
import app.workpulse.data.db.AppEventEntity
import app.workpulse.data.db.CollectorStateEntity
import app.workpulse.data.db.DailyUsageEntity
import app.workpulse.data.db.InstalledPackageEntity
import app.workpulse.data.db.UsageSessionEntity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.ZoneId

/**
 * Reads usage events into sessions, keeps per-day totals current, and tracks installs/updates/uninstalls.
 * All writes for one collection pass happen in a single transaction together with the checkpoint, so a
 * crash or a second concurrent pass can never count the same events twice.
 */
class ActivityRepository(
    private val db: AppDatabase,
    private val device: DeviceAccess,
    private val settings: SettingsStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** One collection or reconciliation pass at a time, or two overlapping passes could read the same events. */
    private val lock = Mutex()

    /** Events are read up to a few seconds ago so late-written events aren't skipped at the boundary. */
    private val readLagMs = 5_000L
    private val keepRawDays = 35L

    sealed interface CollectResult {
        data object Disabled : CollectResult
        data object NoPermission : CollectResult
        data class Done(val newSessions: Int, val daysUpdated: Int) : CollectResult
    }

    suspend fun collect(): CollectResult = lock.withLock { collectLocked() }

    private suspend fun collectLocked(): CollectResult {
        if (!settings.current().monitoringEnabled) return CollectResult.Disabled
        if (!device.hasUsageAccess()) return CollectResult.NoPermission
        val now = clock()
        val z = zone()
        val stored = db.usage().state()
        val state = stored?.let { decodeState(it) } ?: BuilderState(lastEventMs = startOfToday(now, z))
        val from = stored?.checkpointMs ?: startOfToday(now, z)
        val to = (now - readLagMs).coerceAtLeast(from)

        val result = SessionBuilder.process(state, device.queryEvents(from, to), to, device.bootTimeMs())
        val touched = HashSet<LocalDate>()
        db.withTransaction {
            if (result.sessions.isNotEmpty()) {
                db.usage().insertSessions(result.sessions.map { UsageSessionEntity(0, it.packageName, it.startMs, it.endMs) })
            }
            db.usage().saveState(
                CollectorStateEntity(1, to, result.state.lastEventMs,
                    json.encodeToString(BuilderState.serializer(), result.state)),
            )
        }
        for (s in result.sessions) {
            var d = DailyAggregator.dateOf(s.startMs, z)
            val last = DailyAggregator.dateOf(s.endMs - 1, z)
            while (!d.isAfter(last)) { touched += d; d = d.plusDays(1) }
        }
        touched += DailyAggregator.dateOf(now, z)
        for (d in touched) recomputeDay(d, z)
        db.usage().pruneSessions(now - keepRawDays * 86_400_000L)
        return CollectResult.Done(result.sessions.size, touched.size)
    }

    /** Rebuilds one day's totals from raw sessions. Rows whose numbers didn't change keep their sync state. */
    suspend fun recomputeDay(date: LocalDate, z: ZoneId = zone()) {
        val start = DailyAggregator.startOfDay(date, z)
        val end = DailyAggregator.startOfDay(date.plusDays(1), z)
        val sessions = db.usage().sessionsBetween(start, end).map {
            Session(it.packageName, maxOf(it.startMs, start), minOf(it.endMs, end))
        }
        val stats = DailyAggregator.aggregate(sessions, z, device.excludedFromUsage())[date].orEmpty()
        val deviceId = settings.deviceId()
        val dateStr = date.toString()
        val existing = db.usage().dailyFor(dateStr).associateBy { it.id }
        val now = clock()
        val rows = stats.map { (pkg, st) ->
            val id = Ids.stable(deviceId, dateStr, pkg)
            val candidate = DailyUsageEntity(
                id = id, date = dateStr, packageName = pkg, appName = device.appLabel(pkg) ?: existing[id]?.appName,
                firstUsedMs = st.firstStartMs, lastUsedMs = st.lastEndMs, foregroundMs = st.foregroundMs,
                sessions = st.sessions, timezone = z.id, updatedAtMs = now,
            )
            val old = existing[id]
            if (old != null && old.copy(updatedAtMs = 0, syncedAtMs = null, appName = null) ==
                candidate.copy(updatedAtMs = 0, appName = null)
            ) old else candidate.copy(
                syncedAtMs = old?.syncedAtMs,
                updatedAtMs = maxOf(now, (old?.updatedAtMs ?: 0L) + 1, (old?.syncedAtMs ?: 0L) + 1),
            )
        }
        db.withTransaction {
            if (rows.isEmpty()) db.usage().deleteDaily(dateStr) else {
                db.usage().deleteDailyExcept(dateStr, rows.map { it.id })
                db.usage().upsertDaily(rows)
            }
        }
    }

    /** Live figures for today including apps still open, without persisting the open part. */
    suspend fun todayLive(): List<DailyUsageEntity> {
        val z = zone()
        val now = clock()
        val today = DailyAggregator.dateOf(now, z)
        val persisted = db.usage().dailyFor(today.toString()).associateBy { it.packageName }.toMutableMap()
        val st = db.usage().state()?.let { decodeState(it) } ?: return persisted.values.sortedByDescending { it.foregroundMs }
        val start = DailyAggregator.startOfDay(today, z)
        val open = SessionBuilder.provisional(st, now).map { Session(it.packageName, maxOf(it.startMs, start), it.endMs) }
        val extra = DailyAggregator.aggregate(open, z, device.excludedFromUsage())[today].orEmpty()
        for ((pkg, s) in extra) {
            val p = persisted[pkg]
            persisted[pkg] = if (p == null) DailyUsageEntity(
                Ids.stable("live", pkg), today.toString(), pkg, device.appLabel(pkg), s.firstStartMs, s.lastEndMs,
                s.foregroundMs, s.sessions, z.id, now,
            ) else p.copy(foregroundMs = p.foregroundMs + s.foregroundMs, lastUsedMs = maxOf(p.lastUsedMs ?: 0, s.lastEndMs))
        }
        return persisted.values.sortedByDescending { it.foregroundMs }
    }

    // ------------------------------------------------------------------ install / update / uninstall

    suspend fun reconcilePackages(broadcastPackage: String? = null): Int = lock.withLock { reconcileLocked(broadcastPackage) }

    private suspend fun reconcileLocked(broadcastPackage: String?): Int {
        val s = settings.current()
        if (!s.monitoringEnabled) return 0
        val now = clock()
        val stored = db.events().inventory().associate {
            it.packageName to PackageSnapshot(it.packageName, it.appName, it.firstInstallMs, it.lastUpdateMs, it.versionName)
        }
        val current = device.launchablePackages()
        val baseline = !s.inventoryBaselineDone || stored.isEmpty()
        val change = InventoryDiff.diff(stored, current, now, baseline)
        db.events().applyInventoryChange(
            change.events.map { it.toEntity(if (it.packageName == broadcastPackage) "broadcast" else "reconciliation", now) },
            change.upserts.map { InstalledPackageEntity(it.packageName, it.appName, it.firstInstallMs, it.lastUpdateMs, it.versionName, now) },
            change.removals,
        )
        if (baseline) settings.setInventoryBaselineDone(true)
        return change.events.size
    }

    /** A removal broadcast gives the exact uninstall time, so the event is not approximate. */
    suspend fun onPackageRemoved(packageName: String) = lock.withLock {
        if (!settings.current().monitoringEnabled) return@withLock
        val old = db.events().inventory().firstOrNull { it.packageName == packageName } ?: return@withLock
        if (device.snapshotOf(packageName) != null) return@withLock // still installed (e.g. one user profile)
        val snap = PackageSnapshot(old.packageName, old.appName, old.firstInstallMs, old.lastUpdateMs, old.versionName)
        val now = clock()
        val event = DetectedEvent(InventoryDiff.uninstallId(snap), InventoryDiff.UNINSTALLED, packageName,
            old.appName, old.versionName, now, false)
        db.events().applyInventoryChange(listOf(event.toEntity("broadcast", now)), emptyList(), listOf(packageName))
    }

    // ------------------------------------------------------------------ switches and deletion

    /** Turning monitoring on never backfills the period it was off; the first ever start reads today so far. */
    suspend fun setMonitoring(enabled: Boolean) = lock.withLock {
        val now = clock()
        val had = db.usage().state() != null
        settings.setMonitoring(enabled, now)
        if (enabled) {
            if (had) {
                db.usage().saveState(CollectorStateEntity(1, now, now, json.encodeToString(BuilderState.serializer(), BuilderState(lastEventMs = now))))
            }
            settings.setInventoryBaselineDone(false) // re-baseline: changes made while off are not reported
        }
    }

    suspend fun deleteLocalActivityData() = lock.withLock {
        db.withTransaction {
            db.usage().clearSessions()
            db.usage().clearState()
            db.usage().clearDaily()
            db.events().clear()
            db.events().clearInventory()
            db.reports().clear()
            db.syncLog().clear("activity")
        }
        settings.setInventoryBaselineDone(false)
        if (settings.current().monitoringEnabled) {
            val now = clock()
            db.usage().saveState(CollectorStateEntity(1, now, now, json.encodeToString(BuilderState.serializer(), BuilderState(lastEventMs = now))))
        }
    }

    private fun decodeState(e: CollectorStateEntity): BuilderState =
        runCatching { json.decodeFromString(BuilderState.serializer(), e.openJson) }.getOrElse { BuilderState(lastEventMs = e.lastEventMs) }

    private fun startOfToday(now: Long, z: ZoneId) = DailyAggregator.startOfDay(DailyAggregator.dateOf(now, z), z)

    private fun DetectedEvent.toEntity(detectedBy: String, now: Long) = AppEventEntity(
        id, type, packageName, appName, versionName, occurredAtMs, detectedBy, approximate, now,
    )
}
