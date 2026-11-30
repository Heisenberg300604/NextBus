package com.ncs.nextbus.core.data

import com.ncs.nextbus.core.common.GeoMath
import com.ncs.nextbus.core.data.repository.LiveFeedRules
import com.ncs.nextbus.core.data.simulator.BusSimulator
import com.ncs.nextbus.core.model.DataMode
import com.ncs.nextbus.core.model.DelayReason
import com.ncs.nextbus.core.model.DelayReport
import com.ncs.nextbus.core.model.Direction
import com.ncs.nextbus.core.model.LocationFix
import com.ncs.nextbus.core.model.ServiceRun
import com.ncs.nextbus.testing.FIXED_NOW
import com.ncs.nextbus.testing.seedNetwork
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveFeedRulesTest {
    private val route = seedNetwork.routesById.getValue("st2")
    private val bus = seedNetwork.buses.first { it.routeId == "st2" }

    private fun run(direction: Direction) =
        ServiceRun("run", DataMode.LIVE, bus.id, route.id, direction, "D102", FIXED_NOW - 60_000, null)

    private fun fixBetween(a: Int, b: Int) = LocationFix(
        point = GeoMath.interpolate(route.stops[a].stop.location, route.stops[b].stop.location, 0.5),
        accuracyMeters = 10f,
        speedMetersPerSecond = 6f,
        bearingDegrees = null,
        recordedAtMillis = FIXED_NOW,
    )

    private fun delay(minutes: Int) = DelayReport("d", DataMode.LIVE, "run", bus.id, route.id, "D102", minutes, DelayReason.TRAFFIC, "", FIXED_NOW)

    @Test
    fun `a gps fix projects onto the route and predicts only stops ahead`() {
        val live = LiveFeedRules.project(route, bus, run(Direction.OUTBOUND), fixBetween(2, 3), null, FIXED_NOW)
        assertFalse(live.isSimulated)
        assertEquals(3, live.nextStopIndex)
        assertEquals((3..route.stops.lastIndex).toList(), live.predictions.map { it.stopIndex })
        val etas = live.predictions.map { it.etaSeconds }
        assertEquals(etas.sorted(), etas)
        assertNull(live.etaSecondsTo(route.stops[1].stop.id, Direction.OUTBOUND))
    }

    @Test
    fun `inbound runs count stops down towards the origin`() {
        val live = LiveFeedRules.project(route, bus, run(Direction.INBOUND), fixBetween(2, 3), null, FIXED_NOW)
        assertEquals(2, live.nextStopIndex)
        assertEquals((2 downTo 0).toList(), live.predictions.map { it.stopIndex })
    }

    @Test
    fun `reported delays push every eta back and are shown`() {
        val onTime = LiveFeedRules.project(route, bus, run(Direction.OUTBOUND), fixBetween(2, 3), null, FIXED_NOW)
        val late = LiveFeedRules.project(route, bus, run(Direction.OUTBOUND), fixBetween(2, 3), delay(15), FIXED_NOW)
        onTime.predictions.zip(late.predictions).forEach { (a, b) -> assertEquals(a.etaSeconds + 15 * 60, b.etaSeconds) }
        assertEquals(15, late.reportedDelay?.minutes)
        assertTrue(late.isDelayed)
    }

    @Test
    fun `old fixes age the prediction and the freshness`() {
        val fix = fixBetween(2, 3).copy(recordedAtMillis = FIXED_NOW - 10 * 60_000)
        val live = LiveFeedRules.project(route, bus, run(Direction.OUTBOUND), fix, null, FIXED_NOW)
        assertEquals(10 * 60_000L, live.reportAgeMillis)
        assertEquals(com.ncs.nextbus.core.model.Freshness.OFFLINE, live.freshness)
    }

    @Test
    fun `simulated buses are always flagged as simulated`() {
        assertTrue(BusSimulator(seedNetwork).snapshot(FIXED_NOW).all { it.isSimulated && it.feedTimeMillis == FIXED_NOW })
    }

    @Test
    fun `scheduled minutes interpolate between stops`() {
        val a = route.stops[1]
        val b = route.stops[2]
        val mid = (a.distanceFromStartMeters + b.distanceFromStartMeters) / 2
        assertEquals((a.minutesFromStart + b.minutesFromStart) / 2, LiveFeedRules.scheduledMinutesAt(route, mid), 1e-6)
    }
}
