package app.workpulse.monitor

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Process
import android.provider.Settings
import java.util.concurrent.ConcurrentHashMap

/** Everything that touches Android system services, behind an interface so logic can be tested off-device. */
interface DeviceAccess {
    fun hasUsageAccess(): Boolean
    fun queryEvents(fromMs: Long, toMs: Long): List<RawEvent>
    fun launchablePackages(): Map<String, PackageSnapshot>
    fun snapshotOf(packageName: String): PackageSnapshot?
    fun appLabel(packageName: String): String?
    fun excludedFromUsage(): Set<String>
    /** Wall-clock time of the last boot. */
    fun bootTimeMs(): Long = System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime()
}

class AndroidDeviceAccess(private val context: Context) : DeviceAccess {
    private val pm: PackageManager = context.packageManager
    private val labels = ConcurrentHashMap<String, String>()

    override fun hasUsageAccess(): Boolean {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        return if (mode == AppOpsManager.MODE_DEFAULT) {
            context.checkCallingOrSelfPermission(android.Manifest.permission.PACKAGE_USAGE_STATS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            mode == AppOpsManager.MODE_ALLOWED
        }
    }

    override fun queryEvents(fromMs: Long, toMs: Long): List<RawEvent> {
        if (toMs <= fromMs) return emptyList()
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val events = usm.queryEvents(fromMs, toMs) ?: return emptyList()
        val out = ArrayList<RawEvent>()
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            out += RawEvent(e.timeStamp, e.eventType, e.packageName, e.className)
        }
        return out
    }

    override fun launchablePackages(): Map<String, PackageSnapshot> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val pkgs = queryActivities(intent).map { it.activityInfo.packageName }.toSet()
        return pkgs.mapNotNull { snapshotOf(it) }.associateBy { it.packageName }
    }

    override fun snapshotOf(packageName: String): PackageSnapshot? = try {
        val info: PackageInfo = if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION") pm.getPackageInfo(packageName, 0)
        }
        PackageSnapshot(packageName, appLabel(packageName), info.firstInstallTime, info.lastUpdateTime, info.versionName)
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    override fun appLabel(packageName: String): String? {
        labels[packageName]?.let { return it }
        return try {
            val ai = if (Build.VERSION.SDK_INT >= 33) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION") pm.getApplicationInfo(packageName, 0)
            }
            pm.getApplicationLabel(ai).toString().also { labels[packageName] = it }
        } catch (e: PackageManager.NameNotFoundException) {
            null
        }
    }

    fun appIcon(packageName: String): Drawable? = try {
        pm.getApplicationIcon(packageName)
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    /**
     * The home screen and system UI are not "app usage"; they still act as foreground for session splitting.
     * Only the *default* launcher is excluded: other apps can also declare a home activity (Android's own
     * Settings has a boot-time FallbackHome), and they must still be counted.
     */
    override fun excludedFromUsage(): Set<String> {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val default = if (Build.VERSION.SDK_INT >= 33) {
            pm.resolveActivity(home, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            @Suppress("DEPRECATION") pm.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
        }?.activityInfo?.packageName
        return setOfNotNull(default, "com.android.systemui", "android")
    }

    private fun queryActivities(intent: Intent) = if (Build.VERSION.SDK_INT >= 33) {
        pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION") pm.queryIntentActivities(intent, 0)
    }

    companion object {
        fun usageAccessSettings(context: Context): Intent =
            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                // Android 10+ can open straight to this app's switch on some devices.
                data = android.net.Uri.fromParts("package", context.packageName, null)
            }
    }
}
