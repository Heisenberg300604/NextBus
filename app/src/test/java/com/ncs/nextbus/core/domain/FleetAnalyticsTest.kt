package com.ncs.nextbus.core.domain

import com.ncs.nextbus.core.data.simulator.BusSimulator
import com.ncs.nextbus.core.model.AlertSeverity
import com.ncs.nextbus.core.model.DataMode
import com.ncs.nextbus.core.model.DelayReason
import com.ncs.nextbus.core.model.DelayReport
import com.ncs.nextbus.core.model.RouteStatus
import com.ncs.nextbus.core.model.ServiceAlert
import com.ncs.nextbus.core.notifications.AlertRelevance
import com.ncs.nextbus.testing.FIXED_NOW
import com.ncs.nextbus.testing.seedNetwork
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FleetAnalyticsTest {
    private val buses = BusSimulator(seedNetwork).snapshot(FIXED_NOW)

    private fun delay(id: String, reason: DelayReason, ageMillis: Long) =
        DelayReport(id, DataMode.DEMO, "run", "bus", "st1", "D101", 10, reason, "", FIXED_NOW - ageMillis)

    private fun alert(id: String, routeId: String?, severity: AlertSeverity, removed: Long? = null) =
        ServiceAlert(id, DataMode.DEMO, routeId, "t", "m", severity, "CR01", FIXED_NOW, removed)

    @Test
    fun `counts the feed and the last day of reports`() {
        val a = FleetAnalytics.compute(
            buses = buses,
            delays = listOf(delay("1", DelayReason.TRAFFIC, 60_000), delay("2", DelayReason.TRAFFIC, 2 * 86_400_000L), delay("3", DelayReason.BREAKDOWN, 0)),
            alerts = listOf(alert("a", null, AlertSeverity.INFO), alert("b", "st1", AlertSeverity.INFO, removed = FIXED_NOW)),
            statuses = listOf(RouteStatus("st2", DataMode.DEMO, true, "x", 0, "CR01")),
            nowMillis = FIXED_NOW,
        )
        assertEquals(buses.size, a.busesOnFeed)
        assertEquals(buses.size, a.reporting + a.stale + a.offline)
        assertEquals(2, a.delayReports24h)
        assertEquals(1, a.reportsByReason[DelayReason.TRAFFIC])
        assertEquals(1, a.reportsByReason[DelayReason.BREAKDOWN])
        assertEquals(1, a.activeAlerts)
        assertEquals(1, a.suspendedRoutes)
        assertTrue(a.onTimePercent!! in 0..100)
    }

    @Test
    fun `an empty feed has no percentages`() {
        val a = FleetAnalytics.compute(emptyList(), emptyList(), emptyList(), emptyList(), FIXED_NOW)
        assertNull(a.onTimePercent)
        assertNull(a.averageDelayMinutes)
        assertNull(a.mostDelayedRouteId)
    }

    @Test
    fun `passengers are notified only for favourites and severe network alerts`() {
        val alerts = listOf(
            alert("fav", "st1", AlertSeverity.INFO),
            alert("other", "st2", AlertSeverity.SEVERE),
            alert("net-info", null, AlertSeverity.INFO),
            alert("net-severe", null, AlertSeverity.SEVERE),
            alert("gone", "st1", AlertSeverity.SEVERE, removed = FIXED_NOW),
        )
        assertEquals(listOf("fav", "net-severe"), AlertRelevance.select(alerts, listOf("st1")).map { it.id })
    }
}
