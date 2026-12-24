package app.workpulse

import android.content.Context
import app.workpulse.core.AppConfig
import app.workpulse.core.KeystoreCipher
import app.workpulse.core.SettingsStore
import app.workpulse.data.db.AppDatabase
import app.workpulse.data.remote.AuthRepository
import app.workpulse.data.remote.Supabase
import app.workpulse.jobs.JobRepository
import app.workpulse.monitor.ActivityRepository
import app.workpulse.monitor.AndroidDeviceAccess
import app.workpulse.reports.ReportGenerator
import app.workpulse.sync.ActivitySync
import app.workpulse.sync.WorkScheduler
import app.workpulse.update.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Manual dependency wiring: one instance of each service for the whole process. */
class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val db: AppDatabase = AppDatabase.build(appContext)
    val settings = SettingsStore(appContext, KeystoreCipher())
    val device = AndroidDeviceAccess(appContext)
    val activity = ActivityRepository(db, device, settings)
    val reports = ReportGenerator(db, settings)
    val supabase: Supabase? = if (AppConfig.backendConfigured) Supabase(settings) else null
    val auth = AuthRepository(supabase, settings)
    val activitySync = ActivitySync(db, supabase, settings, registerDevice = { auth.registerDevice() })
    val jobs = JobRepository(db, supabase, settings)
    val updater = Updater(appContext)
    val scheduler = WorkScheduler(appContext)

    fun applySchedules() {
        scope.launch {
            scheduler.apply(settings.current(), AppConfig.backendConfigured, AppConfig.updatesConfigured)
        }
    }

    /** One-time startup work: make jobs visible with no sign-in, and (local demo only) connect the backend. */
    fun bootstrap() {
        scope.launch {
            // Starter job list bundled in the APK, so the Jobs tab is never empty on first open.
            runCatching { appContext.assets.open("seed-jobs.json").bufferedReader().use { it.readText() } }
                .getOrNull()?.let { jobs.seedIfEmpty(it) }
            // No signup: each install gets an anonymous session so activity uploads automatically and stays
            // private under RLS. Nothing the user has to do.
            if (auth.configured && settings.currentSession() == null) {
                runCatching { auth.signInAnonymously() }
            }
            scheduler.apply(settings.current(), AppConfig.backendConfigured, AppConfig.updatesConfigured)
            scheduler.refreshJobsNow() // pull the latest shared jobs (no account needed)
        }
    }
}
