package app.workpulse.monitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InventoryDiffTest {
    private fun snap(pkg: String, first: Long, upd: Long = first, v: String = "1.0") = PackageSnapshot(pkg, pkg.uppercase(), first, upd, v)
    private val now = 9_000_000L

    @Test fun baselineReportsNothing() {
        val c = InventoryDiff.diff(emptyMap(), mapOf("a" to snap("a", 1)), now, isBaseline = true)
        assertTrue(c.events.isEmpty())
        assertEquals(1, c.upserts.size)
    }

    @Test fun newInstallUsesAndroidsInstallTime() {
        val c = InventoryDiff.diff(mapOf("a" to snap("a", 1)), mapOf("a" to snap("a", 1), "b" to snap("b", 500)), now, false)
        val e = c.events.single()
        assertEquals("installed", e.type); assertEquals(500L, e.occurredAtMs); assertFalse(e.approximate)
    }

    @Test fun installedThenUpdatedBetweenChecksReportsBoth() {
        val c = InventoryDiff.diff(mapOf("a" to snap("a", 1)), mapOf("a" to snap("a", 1), "b" to snap("b", 500_000, 560_000, "2.0")), now, false)
        assertEquals(listOf("installed" to null, "updated" to "2.0"), c.events.map { it.type to it.versionName })
        assertEquals(listOf(500_000L, 560_000L), c.events.map { it.occurredAtMs })
    }

    @Test fun reinstallThenUpdateBetweenChecksReportsAllThree() {
        val c = InventoryDiff.diff(mapOf("a" to snap("a", 1, 1, "1.0")), mapOf("a" to snap("a", 500_000, 560_000, "2.0")), now, false)
        assertEquals(listOf("uninstalled", "installed", "updated"), c.events.map { it.type })
    }

    @Test fun updateIsNotUninstallPlusInstall() {
        val c = InventoryDiff.diff(mapOf("a" to snap("a", 1, 1, "1.0")), mapOf("a" to snap("a", 1, 700, "2.0")), now, false)
        assertEquals(listOf("updated"), c.events.map { it.type })
        assertEquals(700L, c.events.single().occurredAtMs)
    }

    @Test fun uninstallIsApproximateWhenOnlyReconciled() {
        val c = InventoryDiff.diff(mapOf("a" to snap("a", 1)), emptyMap(), now, false)
        val e = c.events.single()
        assertEquals("uninstalled", e.type); assertTrue(e.approximate); assertEquals(now, e.occurredAtMs)
        assertEquals(listOf("a"), c.removals)
    }

    @Test fun reinstallIsUninstallThenInstall() {
        val c = InventoryDiff.diff(mapOf("a" to snap("a", 1)), mapOf("a" to snap("a", 800)), now, false)
        assertEquals(listOf("uninstalled", "installed"), c.events.map { it.type })
    }

    @Test fun sameChangeSeenTwiceHasSameId() {
        val old = snap("a", 1)
        val one = InventoryDiff.diff(mapOf("a" to old), emptyMap(), now, false).events.single()
        val two = InventoryDiff.diff(mapOf("a" to old), emptyMap(), now + 60_000, false).events.single()
        assertEquals(one.id, two.id)
        assertEquals(InventoryDiff.uninstallId(old), one.id)
    }

    @Test fun unchangedIsQuiet() {
        val c = InventoryDiff.diff(mapOf("a" to snap("a", 1)), mapOf("a" to snap("a", 1)), now, false)
        assertTrue(c.events.isEmpty() && c.upserts.isEmpty() && c.removals.isEmpty())
    }
}
