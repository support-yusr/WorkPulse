package app.workpulse.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.workpulse.WorkPulseApp
import app.workpulse.core.Format
import app.workpulse.core.Notifications
import app.workpulse.monitor.DailyAggregator
import java.time.LocalDate
import java.time.ZoneId

private val Context.container get() = (applicationContext as WorkPulseApp).container

/** Every 15 minutes: read new usage events and check for app changes missed by broadcasts. */
class CollectWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        c.activity.collect()
        if (inputData.getBoolean(KEY_RECOMPUTE, false)) {
            // Time zone or clock changed: rebuild today and yesterday in the current zone.
            val today = DailyAggregator.dateOf(System.currentTimeMillis(), ZoneId.systemDefault())
            c.activity.recomputeDay(today)
            c.activity.recomputeDay(today.minusDays(1))
        }
        c.activity.reconcilePackages()
        c.scheduler.syncNow() // upload what was just collected (auto-sync, no user action)
        return Result.success()
    }

    companion object { const val KEY_RECOMPUTE = "recompute" }
}

class ReconcileWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        val pkg = inputData.getString(KEY_PACKAGE)
        if (pkg != null && inputData.getBoolean(KEY_REMOVED, false)) c.activity.onPackageRemoved(pkg)
        c.activity.reconcilePackages(broadcastPackage = pkg)
        c.scheduler.syncNow() // upload new install/update/uninstall events right away
        return Result.success()
    }

    companion object {
        const val KEY_PACKAGE = "package"
        const val KEY_REMOVED = "removed"
    }
}

/**
 * Runs at the configured time (23:30 by default). Android may run it a little late to save battery;
 * it always reports on the day it was planned for, and also fills in any day of the past week that has
 * usage but no report (e.g. the phone was off at report time).
 */
class DailyReportWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        val settings = c.settings.current()
        try {
            if (!settings.monitoringEnabled) return Result.success()
            c.activity.collect()
            val target = inputData.getString(KEY_DATE)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: LocalDate.now()
            val report = c.reports.generate(target)
            for (i in 1..7L) {
                val d = target.minusDays(i)
                if (c.db.reports().forDate(d.toString()) == null && c.db.usage().dailyFor(d.toString()).isNotEmpty()) {
                    c.reports.generate(d)
                }
            }
            Notifications.show(applicationContext, Notifications.CHANNEL_REPORTS, 1001,
                "WorkPulse monitoring is on",
                "Today's activity summary was saved. Manage or turn off monitoring in Android's Usage Access settings.",
                "jobs")
            c.scheduler.syncNow()
            return Result.success()
        } finally {
            if (settings.monitoringEnabled) c.scheduler.scheduleReport(settings.reportHour, settings.reportMinute)
        }
    }

    companion object { const val KEY_DATE = "date" }
}

class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        val outcomes = listOf(c.activitySync.run(), c.jobs.sync())
        return when {
            outcomes.any { it is SyncOutcome.Retry } && runAttemptCount < 8 -> Result.retry()
            outcomes.any { it is SyncOutcome.Failed } -> Result.failure()
            else -> Result.success()
        }
    }
}

/** Downloads the shared job list without any account, so jobs stay current with no sign-in. */
class JobsRefreshWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        return when (c.jobs.refreshJobs()) {
            is SyncOutcome.Retry -> if (runAttemptCount < 5) Result.retry() else Result.success()
            is SyncOutcome.Failed -> Result.failure()
            else -> Result.success()
        }
    }
}

class UpdateCheckWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        c.settings.setLastUpdateCheck(System.currentTimeMillis())
        val update = c.updater.check() ?: return Result.success()
        Notifications.show(applicationContext, Notifications.CHANNEL_UPDATES, 1002,
            "WorkPulse ${update.manifest.versionName} is available", "Tap to download and install.", "settings")
        return Result.success()
    }
}
