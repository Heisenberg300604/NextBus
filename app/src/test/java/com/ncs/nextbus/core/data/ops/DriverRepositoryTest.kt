package com.ncs.nextbus.core.data.ops

import com.ncs.nextbus.core.data.sync.OutboxType
import com.ncs.nextbus.core.model.AuditAction
import com.ncs.nextbus.core.model.DataMode
import com.ncs.nextbus.core.model.DelayReason
import com.ncs.nextbus.core.model.Direction
import com.ncs.nextbus.core.model.GeoPoint
import com.ncs.nextbus.core.model.LocationFix
import com.ncs.nextbus.core.model.OpError
import com.ncs.nextbus.core.model.OpResult
import com.ncs.nextbus.testing.OperationsHarness
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DriverRepositoryTest {
    private fun fix(h: OperationsHarness) =
        LocationFix(GeoPoint(28.5562, 77.0870), 8f, 5f, 90f, h.clock.now)

    @Test
    fun `only a signed in driver can start a run`() = runTest {
        val h = OperationsHarness()
        assertEquals(OpResult.Failed(OpError.NOT_SIGNED_IN), h.driver.startRun(h.bus1, Direction.OUTBOUND))
        h.auth.signIn("CR01", "1357")
        assertEquals(OpResult.Failed(OpError.FORBIDDEN), h.driver.startRun(h.bus1, Direction.OUTBOUND))
    }

    @Test
    fun `drivers can only run their assigned buses`() = runTest {
        val h = OperationsHarness()
        h.auth.signIn("D101", "2468")
        assertEquals(OpResult.Failed(OpError.BUS_NOT_ASSIGNED), h.driver.startRun(h.otherRouteBus, Direction.OUTBOUND))
        assertEquals(OpResult.Failed(OpError.NOT_FOUND), h.driver.startRun("no-such-bus", Direction.OUTBOUND))
    }

    @Test
    fun `one active run per driver and per bus`() = runTest {
        val h = OperationsHarness()
        h.auth.signIn("D101", "2468")
        val run = h.driver.startRun(h.bus1, Direction.OUTBOUND)
        assertTrue(run is OpResult.Ok)
        assertEquals(OpResult.Failed(OpError.DRIVER_ALREADY_ON_RUN), h.driver.startRun(h.bus2, Direction.OUTBOUND))

        h.auth.signOut()
        h.auth.signIn("D102", "2468")
        assertEquals(OpResult.Failed(OpError.BUS_ALREADY_IN_SERVICE), h.driver.startRun(h.bus1, Direction.INBOUND))
        assertEquals(AuditAction.RUN_STARTED, h.store.audit.value.first { it.action == AuditAction.RUN_STARTED }.action)
    }

    @Test
    fun `runs cannot start on a suspended route`() = runTest {
        val h = OperationsHarness()
        h.auth.signIn("CR01", "1357")
        h.controlRoom.suspendRoute("st1", "Waterlogging at Dhaula Kuan")
        h.auth.signOut()
        h.auth.signIn("D101", "2468")
        assertEquals(OpResult.Failed(OpError.ROUTE_SUSPENDED), h.driver.startRun(h.bus1, Direction.OUTBOUND))
    }

    @Test
    fun `delay reports accept only the allowed values and are idempotent`() = runTest {
        val h = OperationsHarness()
        h.auth.signIn("D101", "2468")
        assertEquals(OpResult.Failed(OpError.NO_ACTIVE_RUN), h.driver.reportDelay(10, DelayReason.TRAFFIC, "", "req-0"))
        h.driver.startRun(h.bus1, Direction.OUTBOUND)

        assertEquals(OpResult.Failed(OpError.INVALID_DELAY), h.driver.reportDelay(7, DelayReason.TRAFFIC, "", "req-1"))
        assertEquals(OpResult.Failed(OpError.INVALID_INPUT), h.driver.reportDelay(5, DelayReason.OTHER, "x".repeat(141), "req-1"))

        assertTrue(h.driver.reportDelay(15, DelayReason.BREAKDOWN, " Tyre ", "req-2") is OpResult.Ok)
        assertTrue(h.driver.reportDelay(15, DelayReason.BREAKDOWN, " Tyre ", "req-2") is OpResult.Ok)
        assertEquals(1, h.store.delays.value.size)
        assertEquals("Tyre", h.store.delays.value.single().note)
        assertEquals(1, h.store.audit.value.count { it.action == AuditAction.DELAY_REPORTED })
    }

    @Test
    fun `demo runs stay local while live runs are queued for upload`() = runTest {
        val demo = OperationsHarness(DataMode.DEMO)
        demo.auth.signIn("D101", "2468")
        demo.driver.startRun(demo.bus1, Direction.OUTBOUND)
        demo.driver.reportDelay(5, DelayReason.TRAFFIC, "", "r1")
        assertTrue(demo.outbox.rows.value.isEmpty())

        val live = OperationsHarness(DataMode.LIVE)
        live.auth.signIn("D101", "2468")
        val run = (live.driver.startRun(live.bus1, Direction.OUTBOUND) as OpResult.Ok).value
        live.driver.reportDelay(5, DelayReason.TRAFFIC, "", "r1")
        assertEquals(OpResult.Ok(Unit), live.driver.recordFix(run.id, fix(live)))
        live.driver.endRun()
        assertEquals(
            listOf(OutboxType.RUN_STARTED, OutboxType.DELAY_REPORTED, OutboxType.LOCATION, OutboxType.RUN_ENDED),
            live.outbox.rows.value.map { it.item.type },
        )
        assertEquals(DataMode.LIVE, run.mode)
    }

    @Test
    fun `gps is recorded only for the driver's own active live run`() = runTest {
        val h = OperationsHarness(DataMode.LIVE)
        h.auth.signIn("D101", "2468")
        val run = (h.driver.startRun(h.bus1, Direction.OUTBOUND) as OpResult.Ok).value
        h.auth.signOut()
        h.auth.signIn("D102", "2468")
        assertEquals(OpResult.Failed(OpError.RUN_NOT_OWNED), h.driver.recordFix(run.id, fix(h)))

        val demo = OperationsHarness(DataMode.DEMO)
        demo.auth.signIn("D101", "2468")
        val demoRun = (demo.driver.startRun(demo.bus1, Direction.OUTBOUND) as OpResult.Ok).value
        assertEquals(OpResult.Failed(OpError.INVALID_INPUT), demo.driver.recordFix(demoRun.id, fix(demo)))
        h.auth.signOut()
        h.auth.signIn("D101", "2468")
        val bad = fix(h).copy(point = GeoPoint(123.0, 0.0))
        assertEquals(OpResult.Failed(OpError.INVALID_INPUT), h.driver.recordFix(run.id, bad))
    }

    @Test
    fun `ending a run is terminal`() = runTest {
        val h = OperationsHarness()
        h.auth.signIn("D101", "2468")
        h.driver.startRun(h.bus1, Direction.OUTBOUND)
        assertTrue(h.driver.endRun() is OpResult.Ok)
        assertEquals(OpResult.Failed(OpError.NO_ACTIVE_RUN), h.driver.endRun())
        assertTrue(h.store.runs.value.single().endedAtMillis != null)
    }

    @Test
    fun `dashboard shows assigned buses and the active run`() = runTest {
        val h = OperationsHarness()
        assertEquals(OpResult.Failed(OpError.NOT_SIGNED_IN), h.driver.observeDashboard().first())
        h.auth.signIn("D101", "2468")
        h.driver.startRun(h.bus2, Direction.INBOUND)
        val dashboard = (h.driver.observeDashboard().first() as OpResult.Ok).value
        assertEquals(listOf(h.bus1, h.bus2).sorted(), dashboard.assignedBuses.map { it.bus.id }.sorted())
        assertEquals(h.bus2, dashboard.activeRun?.bus?.id)
        assertEquals(Direction.INBOUND, dashboard.activeRun?.run?.direction)
    }

    @Test
    fun `consent is the driver's own choice and audited`() = runTest {
        val h = OperationsHarness()
        h.auth.signIn("D101", "2468")
        assertEquals(OpResult.Ok(Unit), h.driver.setShareContactConsent(true))
        assertTrue(h.store.staff("D101")!!.shareContactInSos)
        assertEquals(AuditAction.CONSENT_CHANGED, h.store.audit.value.last().action)
    }
}
