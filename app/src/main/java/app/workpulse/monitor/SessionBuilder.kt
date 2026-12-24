package app.workpulse.monitor

import kotlinx.serialization.Serializable

/** The subset of android.app.usage.UsageEvents.Event this module needs (kept Android-free for tests). */
data class RawEvent(val timeMs: Long, val type: Int, val packageName: String?, val className: String?)

@Serializable
data class OpenApp(
    val startMs: Long,
    /** Resumed activities per class. A count, not a set: two instances of one screen need two pauses. */
    val classes: Map<String, Int>,
    /** Set when the app's last activity paused; the session ends here unless the app returns quickly. */
    val pendingCloseAt: Long? = null,
)

@Serializable
data class BuilderState(
    val open: Map<String, OpenApp> = emptyMap(),
    val lastEventMs: Long = 0,
    /** Events up to this time have been read: an open app was still in the foreground then. */
    val readUntilMs: Long = 0,
    /** Wall-clock time the device last booted, to detect a restart between reads. */
    val bootTimeMs: Long = 0,
)

data class Session(val packageName: String, val startMs: Long, val endMs: Long) {
    val durationMs get() = endMs - startMs
}

data class BuildResult(val state: BuilderState, val sessions: List<Session>)

/**
 * Turns the system's usage event stream into foreground sessions.
 *
 * Rules, chosen so usage is never double-counted:
 *  - Only one app counts as foreground at a time. When another package's activity resumes, any app
 *    still marked open is closed at that instant. (In split-screen the second app is not counted.)
 *  - Screen off, keyguard shown and shutdown close every open app.
 *  - A device start-up with apps still open means the device went down unseen (battery pull, crash):
 *    those sessions end at the last event recorded before the restart, not at the restart.
 *  - An app whose activities all pause but which returns within [MERGE_GAP_MS], with no other app in
 *    between, continues the same session (activity transitions inside one app).
 *  - A restart is detected from the boot time, not only from DEVICE_STARTUP, because Android may log the
 *    launcher resuming before STARTUP, and an abrupt reboot may never write DEVICE_SHUTDOWN at all. Apps
 *    open before a restart end at the last read (when they were known to be in use), never after it.
 *  - Only RESUMED/PAUSED decide foreground time. STOPPED always follows PAUSED and can arrive late for an
 *    older instance of a screen that has since been reopened (seen on Android 16 Settings), so it is ignored.
 */
object SessionBuilder {
    const val ACTIVITY_RESUMED = 1
    const val ACTIVITY_PAUSED = 2
    const val SCREEN_INTERACTIVE = 15
    const val SCREEN_NON_INTERACTIVE = 16
    const val KEYGUARD_SHOWN = 17
    const val KEYGUARD_HIDDEN = 18
    const val ACTIVITY_STOPPED = 23 // read but deliberately ignored, see class comment
    const val DEVICE_SHUTDOWN = 26
    const val DEVICE_STARTUP = 27

    const val MERGE_GAP_MS = 15_000L

    const val REBOOT_TOLERANCE_MS = 60_000L

    fun process(state: BuilderState, events: List<RawEvent>, nowMs: Long, bootTimeMs: Long = state.bootTimeMs): BuildResult {
        val open = state.open.toMutableMap()
        val out = ArrayList<Session>()
        var last = state.lastEventMs

        fun finalize(pkg: String, endMs: Long) {
            val o = open.remove(pkg) ?: return
            if (endMs > o.startMs) out += Session(pkg, o.startMs, endMs)
        }

        fun closeAll(atMs: Long) {
            for (pkg in open.keys.toList()) {
                val o = open.getValue(pkg)
                finalize(pkg, minOf(o.pendingCloseAt ?: atMs, atMs).coerceAtLeast(o.startMs))
            }
        }

        fun expirePending(atMs: Long) {
            for ((pkg, o) in open.entries.toList()) {
                val p = o.pendingCloseAt ?: continue
                if (atMs - p > MERGE_GAP_MS) finalize(pkg, p)
            }
        }

        // A restart since the last read is applied where it happened in the stream: after any events that
        // Android saved before shutting down, and before the first event of the new boot.
        var rebootPending = state.bootTimeMs != 0L && kotlin.math.abs(bootTimeMs - state.bootTimeMs) > REBOOT_TOLERANCE_MS
        fun applyReboot() {
            if (!rebootPending) return
            rebootPending = false
            closeAll(minOf(maxOf(state.readUntilMs, last), bootTimeMs))
        }

        for (e in events.sortedBy { it.timeMs }) {
            val t = e.timeMs
            if (rebootPending && t >= bootTimeMs) applyReboot()
            expirePending(t)
            when (e.type) {
                ACTIVITY_RESUMED -> {
                    val pkg = e.packageName ?: continue
                    val cls = e.className ?: pkg
                    for (other in open.keys.filter { it != pkg }) {
                        finalize(other, open.getValue(other).pendingCloseAt ?: t)
                    }
                    val o = open[pkg]
                    open[pkg] = if (o == null) OpenApp(t, mapOf(cls to 1))
                    else o.copy(classes = o.classes + (cls to (o.classes[cls] ?: 0) + 1), pendingCloseAt = null)
                }
                ACTIVITY_PAUSED -> {
                    val pkg = e.packageName ?: continue
                    val o = open[pkg] ?: continue
                    val cls = e.className ?: pkg
                    val left = (o.classes[cls] ?: 0) - 1
                    val remaining = if (left > 0) o.classes + (cls to left) else o.classes - cls
                    open[pkg] = if (remaining.isEmpty()) {
                        o.copy(classes = emptyMap(), pendingCloseAt = o.pendingCloseAt ?: t)
                    } else {
                        o.copy(classes = remaining)
                    }
                }
                SCREEN_NON_INTERACTIVE, KEYGUARD_SHOWN, DEVICE_SHUTDOWN -> closeAll(t)
                DEVICE_STARTUP -> closeAll(last)
                else -> Unit
            }
            last = maxOf(last, t)
        }
        applyReboot() // restart but no new-boot events in this batch yet
        expirePending(nowMs)
        return BuildResult(BuilderState(open, last, readUntilMs = nowMs, bootTimeMs = bootTimeMs), out)
    }

    /** Sessions still in progress, for live "today" figures. They are never persisted. */
    fun provisional(state: BuilderState, nowMs: Long): List<Session> =
        state.open.mapNotNull { (pkg, o) ->
            val end = o.pendingCloseAt ?: nowMs
            if (end > o.startMs) Session(pkg, o.startMs, end) else null
        }
}
