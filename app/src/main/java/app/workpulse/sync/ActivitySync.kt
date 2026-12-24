package app.workpulse.sync

import app.workpulse.core.SettingsStore
import app.workpulse.data.db.AppDatabase
import app.workpulse.data.db.SyncLogEntity
import app.workpulse.data.remote.ApiError
import app.workpulse.data.remote.AppEventDto
import app.workpulse.data.remote.AppUsageDto
import app.workpulse.data.remote.AuthExpired
import app.workpulse.data.remote.DailyReportDto
import app.workpulse.data.remote.NotSignedIn
import app.workpulse.data.remote.Supabase
import app.workpulse.data.remote.SupabaseJson
import app.workpulse.data.remote.SyncHistoryDto
import app.workpulse.data.remote.orThrow
import kotlinx.serialization.json.encodeToJsonElement
import java.io.IOException
import java.time.Instant

sealed interface SyncOutcome {
    data class Ok(val uploaded: Int) : SyncOutcome
    data object Skipped : SyncOutcome           // not signed in, uploads off, or no backend
    data class Retry(val reason: String) : SyncOutcome
    data class Failed(val reason: String) : SyncOutcome
}

/**
 * Uploads pending activity rows. Every row has a deterministic id and is sent as an upsert, so a retry
 * after a lost response re-sends the same rows without creating duplicates. A row is marked synced only
 * if it hasn't changed since the snapshot that was uploaded.
 */
class ActivitySync(
    private val db: AppDatabase,
    private val supabase: Supabase?,
    private val settings: SettingsStore,
    private val registerDevice: suspend () -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun run(): SyncOutcome {
        val api = supabase ?: return SyncOutcome.Skipped
        if (!settings.current().uploadActivity) return SyncOutcome.Skipped
        val session = api.validSession() ?: return SyncOutcome.Skipped
        val started = clock()
        var uploaded = 0
        val deviceId = settings.deviceId()
        return try {
            registerDevice()

            while (true) {
                val batch = db.usage().pendingDaily(200)
                if (batch.isEmpty()) break
                val dtos = batch.map {
                    AppUsageDto(it.id, session.userId, deviceId, it.date, it.packageName, it.appName,
                        it.firstUsedMs?.let(::iso), it.lastUsedMs?.let(::iso), it.foregroundMs, it.sessions, it.timezone)
                }
                api.rest.upsert("app_usage", "id", SupabaseJson.encodeToJsonElement(dtos)).orThrow()
                val now = clock()
                batch.forEach { db.usage().markDailySynced(it.id, it.updatedAtMs, now) }
                uploaded += batch.size
                if (batch.size < 200) break
            }

            while (true) {
                val batch = db.events().pending(200)
                if (batch.isEmpty()) break
                val dtos = batch.map {
                    AppEventDto(it.id, session.userId, deviceId, it.eventType, it.packageName, it.appName,
                        it.versionName, iso(it.occurredAtMs), it.detectedBy, it.approximate)
                }
                api.rest.upsert("app_events", "id", SupabaseJson.encodeToJsonElement(dtos),
                    prefer = "resolution=ignore-duplicates,return=minimal").orThrow()
                db.events().markSynced(batch.map { it.id }, clock())
                uploaded += batch.size
                if (batch.size < 200) break
            }

            val reports = db.reports().pending()
            if (reports.isNotEmpty()) {
                val dtos = reports.map {
                    DailyReportDto(it.id, session.userId, deviceId, it.date, it.timezone, it.totalForegroundMs,
                        it.appCount, it.sessions, it.installs, it.updates, it.uninstalls,
                        SupabaseJson.parseToJsonElement(it.topAppsJson), iso(it.generatedAtMs))
                }
                api.rest.upsert("daily_activity_reports", "id", SupabaseJson.encodeToJsonElement(dtos)).orThrow()
                val now = clock()
                reports.forEach { db.reports().markSynced(it.id, it.generatedAtMs, now) }
                uploaded += reports.size
            }

            log(started, "ok", uploaded, null)
            runCatching {
                api.rest.upsert("sync_history", "id", SupabaseJson.encodeToJsonElement(listOf(
                    SyncHistoryDto(session.userId, deviceId, iso(started), iso(clock()), "ok", uploaded, null))),
                    prefer = "return=minimal")
            }
            SyncOutcome.Ok(uploaded)
        } catch (e: NotSignedIn) {
            SyncOutcome.Skipped
        } catch (e: ApiError) {
            val status = if (uploaded > 0) "partial" else "failed"
            log(started, status, uploaded, e.message)
            if (e.retryable) SyncOutcome.Retry(e.message ?: "server error") else SyncOutcome.Failed(e.message ?: "rejected")
        } catch (e: IOException) {
            log(started, if (uploaded > 0) "partial" else "failed", uploaded, e.message ?: "network error")
            if (e is AuthExpired) SyncOutcome.Failed(e.message!!) else SyncOutcome.Retry(e.message ?: "network error")
        }
    }

    private suspend fun log(started: Long, status: String, n: Int, error: String?) {
        db.syncLog().insert(SyncLogEntity(0, "activity", started, clock(), status, n, error?.take(500)))
        db.syncLog().prune(clock() - 30L * 86_400_000)
    }

    private fun iso(ms: Long) = Instant.ofEpochMilli(ms).toString()
}
