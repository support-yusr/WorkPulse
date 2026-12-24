package app.workpulse.reports

import app.workpulse.core.Ids
import app.workpulse.core.SettingsStore
import app.workpulse.data.db.AppDatabase
import app.workpulse.data.db.DailyReportEntity
import app.workpulse.monitor.DailyAggregator
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.ZoneId

@Serializable
data class TopApp(val packageName: String, val appName: String?, val foregroundMs: Long, val sessions: Int)

class ReportGenerator(
    private val db: AppDatabase,
    private val settings: SettingsStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val json = Json

    /** Builds (or rebuilds) the summary for [date] from the stored daily totals and app events. */
    suspend fun generate(date: LocalDate): DailyReportEntity {
        val z = zone()
        val rows = db.usage().dailyFor(date.toString())
        val from = DailyAggregator.startOfDay(date, z)
        val to = DailyAggregator.startOfDay(date.plusDays(1), z)
        val counts = db.events().countBetween(from, to).associate { it.eventType to it.n }
        val top = rows.sortedByDescending { it.foregroundMs }.take(10)
            .map { TopApp(it.packageName, it.appName, it.foregroundMs, it.sessions) }
        val report = DailyReportEntity(
            id = Ids.stable(settings.deviceId(), "report", date.toString()),
            date = date.toString(),
            timezone = z.id,
            totalForegroundMs = rows.sumOf { it.foregroundMs },
            appCount = rows.size,
            sessions = rows.sumOf { it.sessions },
            installs = counts["installed"] ?: 0,
            updates = counts["updated"] ?: 0,
            uninstalls = counts["uninstalled"] ?: 0,
            topAppsJson = json.encodeToString(ListSerializer(TopApp.serializer()), top),
            generatedAtMs = db.reports().forDate(date.toString()).let { old ->
                maxOf(clock(), (old?.generatedAtMs ?: 0L) + 1, (old?.syncedAtMs ?: 0L) + 1)
            },
            syncedAtMs = db.reports().forDate(date.toString())?.syncedAtMs,
        )
        db.reports().upsert(report)
        return report
    }

    fun topApps(report: DailyReportEntity): List<TopApp> =
        runCatching { json.decodeFromString(ListSerializer(TopApp.serializer()), report.topAppsJson) }.getOrDefault(emptyList())
}
