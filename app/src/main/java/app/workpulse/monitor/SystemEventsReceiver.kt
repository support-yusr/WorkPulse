package app.workpulse.monitor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.workpulse.WorkPulseApp
import kotlinx.coroutines.launch

/** Manifest receiver: works even when the app isn't running. Hands everything to WorkManager. */
class SystemEventsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val c = (context.applicationContext as WorkPulseApp).container
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                c.applySchedules()
                c.scheduler.collectNow()
                c.scheduler.reconcileNow(null, false)
                // Bring the monitor back after a reboot/update (no-op if it can't start from background here).
                c.scope.launch {
                    if (c.settings.current().monitoringEnabled) app.workpulse.sync.MonitorService.start(context)
                }
            }
            Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED -> {
                c.applySchedules()
                c.scheduler.collectNow(recompute = true)
            }
            Intent.ACTION_PACKAGE_FULLY_REMOVED -> {
                intent.data?.schemeSpecificPart?.let { c.scheduler.reconcileNow(it, removed = true) }
            }
        }
    }
}

/** Registered at runtime while the app process is alive (Android no longer delivers these to the manifest). */
class PackageChangeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pkg = intent.data?.schemeSpecificPart ?: return
        val replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
        val c = (context.applicationContext as WorkPulseApp).container
        when (intent.action) {
            Intent.ACTION_PACKAGE_ADDED, Intent.ACTION_PACKAGE_REPLACED -> c.scheduler.reconcileNow(pkg, false)
            // REMOVED with EXTRA_REPLACING is the first half of an update, not an uninstall.
            Intent.ACTION_PACKAGE_REMOVED -> if (!replacing) c.scheduler.reconcileNow(pkg, true)
        }
    }
}
