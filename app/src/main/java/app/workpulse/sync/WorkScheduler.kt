package app.workpulse.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import app.workpulse.core.Settings
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

object Schedule {
    /** Milliseconds from [now] until the next [hour]:[minute] in [zone], and that report's date. DST-safe. */
    fun nextReport(now: ZonedDateTime, hour: Int, minute: Int): Pair<Long, LocalDate> {
        var target = now.toLocalDate().atTime(LocalTime.of(hour, minute)).atZone(now.zone)
        if (!target.isAfter(now)) target = now.toLocalDate().plusDays(1).atTime(LocalTime.of(hour, minute)).atZone(now.zone)
        return (target.toInstant().toEpochMilli() - now.toInstant().toEpochMilli()) to target.toLocalDate()
    }
}

class WorkScheduler(private val context: Context) {
    private val wm get() = WorkManager.getInstance(context)
    private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun apply(s: Settings, backendReady: Boolean, updatesReady: Boolean) {
        if (s.monitoringEnabled) {
            wm.enqueueUniquePeriodicWork(COLLECT, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<CollectWorker>(15, TimeUnit.MINUTES).build())
            scheduleReport(s.reportHour, s.reportMinute)
        } else {
            wm.cancelUniqueWork(COLLECT)
            wm.cancelUniqueWork(REPORT)
        }
        if (backendReady) {
            wm.enqueueUniquePeriodicWork(SYNC_PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS).setConstraints(online)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build())
            // Jobs refresh needs no account, so it runs whenever a backend is reachable.
            wm.enqueueUniquePeriodicWork(JOBS_REFRESH, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<JobsRefreshWorker>(1, TimeUnit.DAYS).setConstraints(online)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build())
        }
        if (updatesReady) {
            wm.enqueueUniquePeriodicWork(UPDATE_CHECK, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<UpdateCheckWorker>(1, TimeUnit.DAYS).setConstraints(online).build())
        }
    }

    /** Re-planned after every run and whenever the time or time zone changes. */
    fun scheduleReport(hour: Int, minute: Int, zone: ZoneId = ZoneId.systemDefault()) {
        val (delay, date) = Schedule.nextReport(ZonedDateTime.now(zone), hour, minute)
        wm.enqueueUniqueWork(REPORT, ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<DailyReportWorker>()
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(DailyReportWorker.KEY_DATE to date.toString()))
                .build())
    }

    /** Upload and download as soon as there is a connection. */
    fun syncNow() {
        wm.enqueueUniqueWork(SYNC_NOW, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(online)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build())
    }

    /** Refresh the shared job list now, without an account. */
    fun refreshJobsNow() {
        wm.enqueueUniqueWork(JOBS_REFRESH_NOW, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<JobsRefreshWorker>().setConstraints(online)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build())
    }

    fun collectNow(recompute: Boolean = false) {
        wm.enqueueUniqueWork(COLLECT_NOW, ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<CollectWorker>().setInputData(workDataOf(CollectWorker.KEY_RECOMPUTE to recompute)).build())
    }

    fun reconcileNow(packageName: String?, removed: Boolean) {
        wm.enqueueUniqueWork(RECONCILE, ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<ReconcileWorker>()
                .setInputData(workDataOf(ReconcileWorker.KEY_PACKAGE to packageName, ReconcileWorker.KEY_REMOVED to removed))
                .build())
    }

    companion object {
        const val COLLECT = "collect-usage"
        const val COLLECT_NOW = "collect-usage-now"
        const val REPORT = "daily-report"
        const val SYNC_PERIODIC = "sync-periodic"
        const val SYNC_NOW = "sync-now"
        const val JOBS_REFRESH = "jobs-refresh"
        const val JOBS_REFRESH_NOW = "jobs-refresh-now"
        const val RECONCILE = "reconcile-packages"
        const val UPDATE_CHECK = "update-check"
    }
}
