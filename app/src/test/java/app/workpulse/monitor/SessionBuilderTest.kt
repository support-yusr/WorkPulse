package app.workpulse.monitor

import app.workpulse.monitor.SessionBuilder.ACTIVITY_PAUSED
import app.workpulse.monitor.SessionBuilder.ACTIVITY_RESUMED
import app.workpulse.monitor.SessionBuilder.ACTIVITY_STOPPED
import app.workpulse.monitor.SessionBuilder.DEVICE_SHUTDOWN
import app.workpulse.monitor.SessionBuilder.DEVICE_STARTUP
import app.workpulse.monitor.SessionBuilder.KEYGUARD_SHOWN
import app.workpulse.monitor.SessionBuilder.SCREEN_NON_INTERACTIVE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionBuilderTest {
    private val S = 1_000L
    private fun r(t: Long, pkg: String, cls: String = "$pkg.Main") = RawEvent(t, ACTIVITY_RESUMED, pkg, cls)
    private fun p(t: Long, pkg: String, cls: String = "$pkg.Main") = RawEvent(t, ACTIVITY_PAUSED, pkg, cls)
    private fun sys(t: Long, type: Int) = RawEvent(t, type, null, null)
    private fun run(vararg e: RawEvent, now: Long = 10_000_000L, state: BuilderState = BuilderState()) =
        SessionBuilder.process(state, e.toList(), now)

    @Test fun simpleSession() {
        val res = run(r(0, "a"), p(60 * S, "a"))
        assertEquals(listOf(Session("a", 0, 60 * S)), res.sessions)
        assertTrue(res.state.open.isEmpty())
    }

    @Test fun switchingAppsNeverOverlaps() {
        // b resumes before a's pause arrives: a must end when b starts, not later.
        val res = run(r(0, "a"), r(30 * S, "b"), p(31 * S, "a"), p(90 * S, "b"))
        assertEquals(listOf(Session("a", 0, 30 * S), Session("b", 30 * S, 90 * S)), res.sessions)
        val total = res.sessions.sumOf { it.durationMs }
        assertEquals("no double counting", 90 * S, total)
    }

    @Test fun activityTransitionInsideOneAppIsOneSession() {
        val res = run(r(0, "a", "A1"), p(10 * S, "a", "A1"), r(10 * S + 200, "a", "A2"), p(50 * S, "a", "A2"))
        assertEquals(listOf(Session("a", 0, 50 * S)), res.sessions)
    }

    @Test fun quickReturnAfterAnotherAppIsANewSession() {
        val res = run(r(0, "a"), p(10 * S, "a"), r(11 * S, "b"), p(12 * S, "b"), r(13 * S, "a"), p(20 * S, "a"))
        assertEquals(3, res.sessions.size)
        assertEquals("a 10s + b 1s + a 7s", 18 * S, res.sessions.sumOf { it.durationMs })
    }

    @Test fun returnAfterGapIsANewSession() {
        val res = run(r(0, "a"), p(10 * S, "a"), r(40 * S, "a"), p(50 * S, "a"))
        assertEquals(listOf(Session("a", 0, 10 * S), Session("a", 40 * S, 50 * S)), res.sessions)
    }

    @Test fun screenOffAndLockCloseEverything() {
        val res = run(r(0, "a"), sys(20 * S, SCREEN_NON_INTERACTIVE), r(100 * S, "b"), sys(130 * S, KEYGUARD_SHOWN))
        assertEquals(listOf(Session("a", 0, 20 * S), Session("b", 100 * S, 130 * S)), res.sessions)
    }

    @Test fun shutdownClosesSessions() {
        val res = run(r(0, "a"), sys(15 * S, DEVICE_SHUTDOWN))
        assertEquals(listOf(Session("a", 0, 15 * S)), res.sessions)
    }

    @Test fun crashWithoutShutdownEndsAtLastEventNotRestart() {
        // a open, last event at 40s, device dies, starts up at 2h: a must not be credited 2 hours.
        val res = run(r(0, "a"), r(40 * S, "a", "a.Other"), sys(7_200 * S, DEVICE_STARTUP))
        assertEquals(listOf(Session("a", 0, 40 * S)), res.sessions)
    }

    @Test fun openSessionCarriesAcrossBatches() {
        val first = run(r(0, "a"), now = 60 * S)
        assertTrue(first.sessions.isEmpty())
        val second = SessionBuilder.process(first.state, listOf(p(120 * S, "a")), 200 * S)
        assertEquals(listOf(Session("a", 0, 120 * S)), second.sessions)
    }

    @Test fun pendingCloseResolvesInNextBatch() {
        // paused 5s before the batch ended: undecided; returns in the next batch within the gap -> one session.
        val first = run(r(0, "a", "A1"), p(55 * S, "a", "A1"), now = 60 * S)
        assertTrue(first.sessions.isEmpty())
        val second = SessionBuilder.process(first.state, listOf(r(62 * S, "a", "A2"), p(90 * S, "a", "A2")), 200 * S)
        assertEquals(listOf(Session("a", 0, 90 * S)), second.sessions)
    }

    @Test fun stoppedAfterPausedDoesNotMoveTheEnd() {
        val res = run(r(0, "a"), p(10 * S, "a"), RawEvent(12 * S, ACTIVITY_STOPPED, "a", "a.Main"))
        assertEquals(listOf(Session("a", 0, 10 * S)), res.sessions)
    }

    /** Exact sequence recorded on the Android 16 emulator (Settings reopening its home screen). */
    @Test fun lateStopOfAnOlderInstanceDoesNotEndTheSession() {
        val home = "com.android.settings.homepage.SettingsHomepageActivity"
        val res = run(
            RawEvent(0, ACTIVITY_RESUMED, "com.android.settings", home),          // instance A
            RawEvent(1 * S, ACTIVITY_PAUSED, "com.android.settings", home),       // A paused
            RawEvent(1 * S, ACTIVITY_RESUMED, "com.android.settings", home),      // instance B
            RawEvent(4 * S, ACTIVITY_STOPPED, "com.android.settings", home),      // late STOP for A
            RawEvent(52 * S, ACTIVITY_PAUSED, "com.android.settings", home),      // B paused
            r(52 * S, "com.google.android.deskclock"),
        )
        assertEquals(Session("com.android.settings", 0, 52 * S), res.sessions.first())
    }

    @Test fun twoInstancesNeedTwoPauses() {
        val res = run(r(0, "a", "X"), r(5 * S, "a", "X"), p(10 * S, "a", "X"), p(80 * S, "a", "X"))
        assertEquals(listOf(Session("a", 0, 80 * S)), res.sessions)
    }

    /** Recorded on the emulator: after an abrupt reboot the launcher resumed BEFORE DEVICE_STARTUP. */
    @Test fun rebootDetectedFromBootTimeEvenWhenStartupComesLate() {
        val boot1 = 100 * S
        val first = SessionBuilder.process(BuilderState(), listOf(r(200 * S, "app.workpulse")), 310 * S, boot1)
        assertTrue(first.sessions.isEmpty())                       // still open at the last read (310 s)
        val boot2 = 500 * S                                        // phone was off ~310-500 s
        val after = SessionBuilder.process(first.state, listOf(
            RawEvent(521 * S, SessionBuilder.SCREEN_INTERACTIVE, "android", null),
            r(521 * S, "com.launcher"),
            sys(522 * S, DEVICE_STARTUP),
        ), 600 * S, boot2)
        assertEquals(Session("app.workpulse", 200 * S, 310 * S), after.sessions.first())
    }

    /** Recorded on the emulator: graceful power-off. Events saved before shutdown must still count. */
    @Test fun gracefulRebootKeepsEventsSavedBeforeShutdown() {
        val first = SessionBuilder.process(BuilderState(), listOf(r(1_000 * S, "com.android.settings")), 1_004 * S, 100 * S)
        val after = SessionBuilder.process(first.state, listOf(
            p(1_028 * S, "com.android.settings"),                 // saved by Android before shutting down
            sys(1_029 * S, DEVICE_SHUTDOWN),
            r(1_202 * S, "com.launcher"),                          // new boot
            sys(1_203 * S, DEVICE_STARTUP),
        ), 1_300 * S, 1_195 * S)
        assertEquals(Session("com.android.settings", 1_000 * S, 1_028 * S), after.sessions.first())
    }

    @Test fun rebootWithNoNewBootEventsYet() {
        val first = SessionBuilder.process(BuilderState(), listOf(r(0, "a")), 50 * S, 100L)
        val after = SessionBuilder.process(first.state, emptyList(), 400 * S, 300 * S)
        assertEquals(listOf(Session("a", 0, 50 * S)), after.sessions)
    }

    @Test fun sameBootIsNotARestart() {
        val first = SessionBuilder.process(BuilderState(), listOf(r(0, "a")), 60 * S, 1_000L)
        val second = SessionBuilder.process(first.state, listOf(p(120 * S, "a")), 200 * S, 1_000L + 2 * S) // clock drift
        assertEquals(listOf(Session("a", 0, 120 * S)), second.sessions)
    }

    @Test fun provisionalIncludesOpenApp() {
        val res = run(r(0, "a"), now = 30 * S)
        assertEquals(listOf(Session("a", 0, 45 * S)), SessionBuilder.provisional(res.state, 45 * S))
    }

    @Test fun eventsOutOfOrderAreSorted() {
        val res = run(p(60 * S, "a"), r(0, "a"))
        assertEquals(listOf(Session("a", 0, 60 * S)), res.sessions)
    }
}
