package app.workpulse

import android.app.Application
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.work.Configuration
import app.workpulse.core.Notifications
import app.workpulse.monitor.PackageChangeReceiver

class WorkPulseApp : Application(), Configuration.Provider {
    lateinit var container: AppContainer
        private set

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setMinimumLoggingLevel(android.util.Log.INFO).build()

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        Notifications.createChannels(this)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
        // Package broadcasts come from the system, which reaches non-exported receivers; other apps can't.
        ContextCompat.registerReceiver(this, PackageChangeReceiver(), filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        container.bootstrap()
    }
}
