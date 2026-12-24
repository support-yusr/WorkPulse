package app.workpulse.monitor

import app.workpulse.core.Ids

data class PackageSnapshot(
    val packageName: String,
    val appName: String?,
    val firstInstallMs: Long,
    val lastUpdateMs: Long,
    val versionName: String?,
)

data class DetectedEvent(
    val id: String,
    val type: String,
    val packageName: String,
    val appName: String?,
    val versionName: String?,
    val occurredAtMs: Long,
    val approximate: Boolean,
)

data class InventoryChange(
    val events: List<DetectedEvent>,
    val upserts: List<PackageSnapshot>,
    val removals: List<String>,
)

/**
 * Compares the stored package snapshot with what is installed now.
 *  - Install and update times come from Android's own firstInstallTime / lastUpdateTime, so they are exact.
 *  - An update keeps firstInstallTime and changes lastUpdateTime: it is reported as "updated",
 *    never as an uninstall followed by an install.
 *  - A changed firstInstallTime means the app was removed and installed again.
 *  - An uninstall is noticed only when the app has gone, so unless a broadcast recorded it, its time is
 *    the moment of discovery and is marked approximate.
 * Event ids are derived from (type, package, install generation, time), so the same change found by a
 * broadcast and again by reconciliation is stored once.
 */
object InventoryDiff {
    const val INSTALLED = "installed"
    const val UPDATED = "updated"
    const val UNINSTALLED = "uninstalled"

    fun installId(p: PackageSnapshot) = Ids.stable("installed", p.packageName, p.firstInstallMs.toString())
    fun updateId(p: PackageSnapshot) = Ids.stable("updated", p.packageName, p.lastUpdateMs.toString())
    fun uninstallId(old: PackageSnapshot) = Ids.stable("uninstalled", old.packageName, old.firstInstallMs.toString())

    fun diff(
        stored: Map<String, PackageSnapshot>,
        current: Map<String, PackageSnapshot>,
        nowMs: Long,
        isBaseline: Boolean,
    ): InventoryChange {
        if (isBaseline) return InventoryChange(emptyList(), current.values.toList(), emptyList())
        val events = ArrayList<DetectedEvent>()
        val upserts = ArrayList<PackageSnapshot>()

        /**
         * Installed (and possibly updated) since the last look. Android reports both times, so an update made
         * before we looked is reported too; the version installed first is then unknown and left empty.
         */
        fun newInstall(now: PackageSnapshot) {
            val updatedSince = now.lastUpdateMs > now.firstInstallMs + 1_000
            events += DetectedEvent(installId(now), INSTALLED, now.packageName, now.appName,
                if (updatedSince) null else now.versionName, now.firstInstallMs, false)
            if (updatedSince) {
                events += DetectedEvent(updateId(now), UPDATED, now.packageName, now.appName, now.versionName, now.lastUpdateMs, false)
            }
        }

        for ((pkg, now) in current) {
            val old = stored[pkg]
            when {
                old == null -> {
                    newInstall(now)
                    upserts += now
                }
                old.firstInstallMs != now.firstInstallMs -> {
                    events += DetectedEvent(uninstallId(old), UNINSTALLED, pkg, old.appName, old.versionName,
                        minOf(nowMs, now.firstInstallMs), true)
                    newInstall(now)
                    upserts += now
                }
                old.lastUpdateMs != now.lastUpdateMs -> {
                    events += DetectedEvent(updateId(now), UPDATED, pkg, now.appName, now.versionName, now.lastUpdateMs, false)
                    upserts += now
                }
                old.appName != now.appName || old.versionName != now.versionName -> upserts += now
            }
        }
        val removals = stored.keys.filter { it !in current }
        for (pkg in removals) {
            val old = stored.getValue(pkg)
            events += DetectedEvent(uninstallId(old), UNINSTALLED, pkg, old.appName, old.versionName, nowMs, true)
        }
        return InventoryChange(events, upserts, removals)
    }
}
