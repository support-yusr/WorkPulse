package app.workpulse.sync

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.workpulse.MainActivity
import app.workpulse.R
import app.workpulse.WorkPulseApp
import app.workpulse.core.Notifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Foreground service that keeps on-device usage collection running on phones whose battery saver
 * suspends background work. It shows a persistent "monitoring is on" notification — which is also the
 * ongoing disclosure to the person using the phone — and collects on a timer as a backstop to
 * WorkManager. It runs only while monitoring is enabled and does nothing to hide itself or to stop
 * the user revoking Usage Access.
 */
class MonitorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loop: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundSafely()
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val c = (applicationContext as WorkPulseApp).container
        if (loop == null) {
            loop = scope.launch {
                while (isActive) {
                    // collect() self-guards: it records nothing while monitoring is off or Usage Access is gone.
                    runCatching { c.activity.collect() }
                    runCatching { c.activity.reconcilePackages() }
                    c.scheduler.syncNow()
                    delay(TimeUnit.MINUTES.toMillis(15))
                }
            }
        }
        return START_STICKY
    }

    private fun startForegroundSafely() {
        val pi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, "settings"),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n: Notification = NotificationCompat.Builder(this, Notifications.CHANNEL_REPORTS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("WorkPulse monitoring is on")
            .setContentText("Recording app usage on this phone. Manage or turn it off in Settings.")
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, n)
            }
        }
    }

    override fun onDestroy() {
        loop?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val NOTIF_ID = 2001
        const val ACTION_STOP = "app.workpulse.action.STOP_MONITOR"

        /** Safe to call from any foreground context; wrapped so a background-start block can't crash the app. */
        fun start(context: Context) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, MonitorService::class.java)) }
        }

        fun stop(context: Context) {
            runCatching { context.startService(Intent(context, MonitorService::class.java).setAction(ACTION_STOP)) }
        }
    }
}
