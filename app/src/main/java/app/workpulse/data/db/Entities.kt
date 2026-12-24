package app.workpulse.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// ----------------------------------------------------------------------------- activity monitor

/** One continuous stretch of an app in the foreground, built from system UsageEvents. Raw data. */
@Entity(
    tableName = "usage_sessions",
    indices = [Index("packageName", "endMs"), Index("startMs"), Index("endMs")],
)
data class UsageSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val packageName: String,
    val startMs: Long,
    val endMs: Long,
)

/** Where the event reader stopped, plus any app still in the foreground at that point. One row. */
@Entity(tableName = "collector_state")
data class CollectorStateEntity(
    @PrimaryKey val id: Int = 1,
    val checkpointMs: Long,
    val lastEventMs: Long,
    val openJson: String,
    val screenOn: Boolean = true,
)

/** Per-day, per-app totals. Uploaded to Supabase app_usage; id is deterministic (device|date|package). */
@Entity(tableName = "daily_usage", indices = [Index(value = ["date", "packageName"], unique = true)])
data class DailyUsageEntity(
    @PrimaryKey val id: String,
    val date: String,               // yyyy-MM-dd in [timezone]
    val packageName: String,
    val appName: String?,
    val firstUsedMs: Long?,
    val lastUsedMs: Long?,
    val foregroundMs: Long,
    val sessions: Int,
    val timezone: String,
    val updatedAtMs: Long,
    val syncedAtMs: Long? = null,   // pending upload while null or older than updatedAtMs
)

@Entity(tableName = "app_events", indices = [Index("occurredAtMs"), Index("syncedAtMs")])
data class AppEventEntity(
    @PrimaryKey val id: String,     // deterministic: same event detected twice gets the same id
    val eventType: String,          // installed | updated | uninstalled
    val packageName: String,
    val appName: String?,
    val versionName: String?,
    val occurredAtMs: Long,
    val detectedBy: String,         // broadcast | reconciliation
    val approximate: Boolean,
    val createdAtMs: Long,
    val syncedAtMs: Long? = null,
)

/** Snapshot of installed launchable apps, diffed to detect changes missed while the app wasn't running. */
@Entity(tableName = "installed_packages")
data class InstalledPackageEntity(
    @PrimaryKey val packageName: String,
    val appName: String?,
    val firstInstallMs: Long,
    val lastUpdateMs: Long,
    val versionName: String?,
    val seenAtMs: Long,
)

@Entity(tableName = "daily_reports", indices = [Index(value = ["date"], unique = true)])
data class DailyReportEntity(
    @PrimaryKey val id: String,
    val date: String,
    val timezone: String,
    val totalForegroundMs: Long,
    val appCount: Int,
    val sessions: Int,
    val installs: Int,
    val updates: Int,
    val uninstalls: Int,
    val topAppsJson: String,
    val generatedAtMs: Long,
    val syncedAtMs: Long? = null,
)

@Entity(tableName = "sync_log", indices = [Index("startedAtMs")])
data class SyncLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,               // activity | jobs
    val startedAtMs: Long,
    val finishedAtMs: Long,
    val status: String,             // ok | partial | failed | skipped
    val itemsUploaded: Int,
    val error: String?,
)

// ----------------------------------------------------------------------------- job portal

@Entity(
    tableName = "jobs",
    indices = [Index(value = ["dedupeKey"], unique = true), Index("postedAt"), Index("country"),
        Index("status"), Index("firstSeenAtMs")],
)
data class JobEntity(
    @PrimaryKey val id: String,
    val dedupeKey: String,
    val origin: String,             // remote | manual | feed
    val ownerId: String?,
    val title: String,
    val company: String,
    val location: String?,
    val city: String?,
    val country: String?,
    val employmentType: String?,
    val experienceLevel: String?,
    val experienceText: String?,
    val industry: String?,
    val summary: String?,
    val postedAt: String?,          // yyyy-MM-dd
    val deadline: String?,
    val applyUrl: String,
    val source: String,
    val sourceUrl: String?,
    val verification: String,       // verified | unverified
    val verificationNote: String?,
    val nationalityRestriction: String?,
    val extraJson: String?,
    val status: String,             // active | expired | unavailable
    val firstSeenAtMs: Long,
    val serverUpdatedAt: String?,   // cursor for incremental download
    val pendingUpload: Boolean = false,
)

/** The private tracker: bookmark and application status for one job. Synced to saved_jobs and job_applications. */
@Entity(tableName = "tracked_jobs", indices = [Index("status"), Index("bookmarked")])
data class TrackedJobEntity(
    @PrimaryKey val jobId: String,
    val applicationId: String,      // stable id for the job_applications row
    val bookmarked: Boolean,
    val status: String?,            // interested | saved | applied | interview | assessment | rejected | offer | closed
    val notes: String?,
    val appliedOn: String?,         // yyyy-MM-dd
    val updatedAtMs: Long,
    val syncedAtMs: Long? = null,
)
