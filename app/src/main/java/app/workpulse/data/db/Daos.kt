package app.workpulse.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

data class EventCount(val eventType: String, val n: Int)

@Dao
interface UsageDao {
    @Query("SELECT * FROM collector_state WHERE id = 1")
    suspend fun state(): CollectorStateEntity?

    @Upsert
    suspend fun saveState(state: CollectorStateEntity)

    @Insert
    suspend fun insertSessions(sessions: List<UsageSessionEntity>)

    @Query("SELECT * FROM usage_sessions WHERE packageName = :pkg ORDER BY endMs DESC LIMIT 1")
    suspend fun lastSession(pkg: String): UsageSessionEntity?

    @Query("UPDATE usage_sessions SET endMs = :endMs WHERE id = :id")
    suspend fun extendSession(id: Long, endMs: Long)

    /** Sessions overlapping [fromMs, toMs). */
    @Query("SELECT * FROM usage_sessions WHERE endMs > :fromMs AND startMs < :toMs ORDER BY startMs")
    suspend fun sessionsBetween(fromMs: Long, toMs: Long): List<UsageSessionEntity>

    @Query("SELECT MIN(startMs) FROM usage_sessions")
    suspend fun earliestSessionStart(): Long?

    @Query("DELETE FROM usage_sessions")
    suspend fun clearSessions()

    @Query("DELETE FROM collector_state")
    suspend fun clearState()

    /** Raw sessions are only needed until their days are aggregated; keep a few weeks for recomputation. */
    @Query("DELETE FROM usage_sessions WHERE endMs < :beforeMs")
    suspend fun pruneSessions(beforeMs: Long)

    // daily aggregates
    @Upsert
    suspend fun upsertDaily(rows: List<DailyUsageEntity>)

    @Query("SELECT * FROM daily_usage WHERE date = :date")
    suspend fun dailyFor(date: String): List<DailyUsageEntity>

    @Query("SELECT * FROM daily_usage WHERE date = :date ORDER BY foregroundMs DESC")
    fun observeDaily(date: String): Flow<List<DailyUsageEntity>>

    @Query("""SELECT packageName, MAX(appName) AS appName, SUM(foregroundMs) AS foregroundMs,
              SUM(sessions) AS sessions, COUNT(DISTINCT date) AS days
              FROM daily_usage WHERE date BETWEEN :from AND :to
              GROUP BY packageName ORDER BY foregroundMs DESC""")
    fun observeRange(from: String, to: String): Flow<List<AppTotal>>

    @Query("""SELECT date, SUM(foregroundMs) AS foregroundMs, SUM(sessions) AS sessions
              FROM daily_usage WHERE date BETWEEN :from AND :to GROUP BY date ORDER BY date""")
    fun observeDayTotals(from: String, to: String): Flow<List<DayTotal>>

    @Query("DELETE FROM daily_usage WHERE date = :date AND id NOT IN (:keepIds)")
    suspend fun deleteDailyExcept(date: String, keepIds: List<String>)

    @Query("DELETE FROM daily_usage WHERE date = :date")
    suspend fun deleteDaily(date: String)

    @Query("SELECT * FROM daily_usage WHERE syncedAtMs IS NULL OR syncedAtMs < updatedAtMs LIMIT :limit")
    suspend fun pendingDaily(limit: Int): List<DailyUsageEntity>

    @Query("UPDATE daily_usage SET syncedAtMs = :at WHERE id = :id AND updatedAtMs = :updatedAtMs")
    suspend fun markDailySynced(id: String, updatedAtMs: Long, at: Long)

    @Query("SELECT COUNT(*) FROM daily_usage WHERE syncedAtMs IS NULL OR syncedAtMs < updatedAtMs")
    fun observePendingDaily(): Flow<Int>

    @Query("DELETE FROM daily_usage")
    suspend fun clearDaily()
}

data class AppTotal(val packageName: String, val appName: String?, val foregroundMs: Long, val sessions: Int, val days: Int)
data class DayTotal(val date: String, val foregroundMs: Long, val sessions: Int)

@Dao
interface EventDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(events: List<AppEventEntity>): List<Long>

    @Query("SELECT * FROM app_events ORDER BY occurredAtMs DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<AppEventEntity>>

    @Query("SELECT * FROM app_events WHERE eventType = :type ORDER BY occurredAtMs DESC LIMIT :limit")
    fun observeRecentOfType(type: String, limit: Int): Flow<List<AppEventEntity>>

    @Query("""SELECT eventType, COUNT(*) AS n FROM app_events
              WHERE occurredAtMs >= :fromMs AND occurredAtMs < :toMs GROUP BY eventType""")
    suspend fun countBetween(fromMs: Long, toMs: Long): List<EventCount>

    @Query("SELECT * FROM app_events WHERE syncedAtMs IS NULL LIMIT :limit")
    suspend fun pending(limit: Int): List<AppEventEntity>

    @Query("UPDATE app_events SET syncedAtMs = :at WHERE id IN (:ids)")
    suspend fun markSynced(ids: List<String>, at: Long)

    @Query("SELECT COUNT(*) FROM app_events WHERE syncedAtMs IS NULL")
    fun observePending(): Flow<Int>

    @Query("DELETE FROM app_events")
    suspend fun clear()

    // inventory
    @Query("SELECT * FROM installed_packages")
    suspend fun inventory(): List<InstalledPackageEntity>

    @Query("SELECT COUNT(*) FROM installed_packages")
    suspend fun inventorySize(): Int

    @Upsert
    suspend fun upsertInventory(rows: List<InstalledPackageEntity>)

    @Query("DELETE FROM installed_packages WHERE packageName IN (:pkgs)")
    suspend fun removeInventory(pkgs: List<String>)

    @Transaction
    suspend fun applyInventoryChange(events: List<AppEventEntity>, upserts: List<InstalledPackageEntity>, removals: List<String>) {
        if (events.isNotEmpty()) insert(events)
        if (upserts.isNotEmpty()) upsertInventory(upserts)
        if (removals.isNotEmpty()) removeInventory(removals)
    }

    @Query("DELETE FROM installed_packages")
    suspend fun clearInventory()
}

@Dao
interface ReportDao {
    @Upsert
    suspend fun upsert(report: DailyReportEntity)

    @Query("SELECT * FROM daily_reports WHERE date = :date")
    suspend fun forDate(date: String): DailyReportEntity?

    @Query("SELECT * FROM daily_reports ORDER BY date DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<DailyReportEntity>>

    @Query("SELECT * FROM daily_reports WHERE syncedAtMs IS NULL OR syncedAtMs < generatedAtMs")
    suspend fun pending(): List<DailyReportEntity>

    @Query("UPDATE daily_reports SET syncedAtMs = :at WHERE id = :id AND generatedAtMs = :generatedAtMs")
    suspend fun markSynced(id: String, generatedAtMs: Long, at: Long)

    @Query("SELECT COUNT(*) FROM daily_reports WHERE syncedAtMs IS NULL OR syncedAtMs < generatedAtMs")
    fun observePending(): Flow<Int>

    @Query("DELETE FROM daily_reports")
    suspend fun clear()
}

@Dao
interface SyncLogDao {
    @Insert
    suspend fun insert(row: SyncLogEntity)

    @Query("SELECT * FROM sync_log WHERE kind = :kind ORDER BY startedAtMs DESC LIMIT :limit")
    fun observe(kind: String, limit: Int): Flow<List<SyncLogEntity>>

    @Query("SELECT * FROM sync_log WHERE kind = :kind AND status = 'ok' ORDER BY finishedAtMs DESC LIMIT 1")
    fun observeLastSuccess(kind: String): Flow<SyncLogEntity?>

    @Query("DELETE FROM sync_log WHERE startedAtMs < :beforeMs")
    suspend fun prune(beforeMs: Long)

    @Query("DELETE FROM sync_log WHERE kind = :kind")
    suspend fun clear(kind: String)
}

@Dao
interface JobDao {
    @Upsert
    suspend fun upsert(jobs: List<JobEntity>)

    @Query("SELECT * FROM jobs WHERE dedupeKey IN (:keys)")
    suspend fun byKeys(keys: List<String>): List<JobEntity>

    @Query("SELECT * FROM jobs WHERE id = :id")
    fun observe(id: String): Flow<JobEntity?>

    @Query("SELECT * FROM jobs WHERE id = :id")
    suspend fun get(id: String): JobEntity?

    @Query("SELECT * FROM jobs")
    fun observeAll(): Flow<List<JobEntity>>

    @Query("SELECT * FROM jobs ORDER BY firstSeenAtMs DESC LIMIT :limit")
    fun observeNewest(limit: Int): Flow<List<JobEntity>>

    @Query("SELECT MAX(serverUpdatedAt) FROM jobs WHERE origin = 'remote'")
    suspend fun remoteCursor(): String?

    @Query("SELECT * FROM jobs WHERE pendingUpload = 1")
    suspend fun pendingUploads(): List<JobEntity>

    @Query("UPDATE jobs SET pendingUpload = 0 WHERE id = :id")
    suspend fun markUploaded(id: String)

    @Query("DELETE FROM jobs WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM jobs WHERE origin = 'remote'")
    suspend fun clearRemote()

    @Query("SELECT COUNT(*) FROM jobs")
    fun observeCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM jobs")
    suspend fun count(): Int
}

@Dao
interface TrackerDao {
    @Upsert
    suspend fun upsert(row: TrackedJobEntity)

    @Upsert
    suspend fun upsertAll(rows: List<TrackedJobEntity>)

    @Query("SELECT * FROM tracked_jobs WHERE jobId = :jobId")
    suspend fun get(jobId: String): TrackedJobEntity?

    @Query("SELECT * FROM tracked_jobs WHERE jobId = :jobId")
    fun observe(jobId: String): Flow<TrackedJobEntity?>

    @Query("SELECT * FROM tracked_jobs")
    fun observeAll(): Flow<List<TrackedJobEntity>>

    @Query("SELECT * FROM tracked_jobs WHERE syncedAtMs IS NULL OR syncedAtMs < updatedAtMs")
    suspend fun pending(): List<TrackedJobEntity>

    @Query("UPDATE tracked_jobs SET syncedAtMs = :at WHERE jobId = :jobId AND updatedAtMs = :updatedAtMs")
    suspend fun markSynced(jobId: String, updatedAtMs: Long, at: Long)

    @Query("DELETE FROM tracked_jobs WHERE bookmarked = 0 AND status IS NULL AND syncedAtMs >= updatedAtMs")
    suspend fun purgeEmptySynced()

    @Query("DELETE FROM tracked_jobs")
    suspend fun clear()
}
