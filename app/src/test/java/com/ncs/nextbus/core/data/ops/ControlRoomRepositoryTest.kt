package com.ncs.nextbus.core.data.ops

import com.ncs.nextbus.core.model.AlertSeverity
import com.ncs.nextbus.core.model.AuditAction
import com.ncs.nextbus.core.model.DataMode
import com.ncs.nextbus.core.model.OpError
import com.ncs.nextbus.core.model.OpResult
import com.ncs.nextbus.testing.OperationsHarness
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlRoomRepositoryTest {
    @Test
    fun `drivers and passengers cannot publish alerts or suspend routes`() = runTest {
        val h = OperationsHarness()
        assertEquals(OpResult.Failed(OpError.NOT_SIGNED_IN), h.controlRoom.publishAlert(null, "Title", "Message", AlertSeverity.INFO))
        h.auth.signIn("D101", "2468")
        assertEquals(OpResult.Failed(OpError.FORBIDDEN), h.controlRoom.publishAlert(null, "Title", "Message", AlertSeverity.INFO))
        assertEquals(OpResult.Failed(OpError.FORBIDDEN), h.controlRoom.suspendRoute("st1", "Reason here"))
        assertEquals(OpResult.Failed(OpError.FORBIDDEN), h.controlRoom.observeAudit().first())
        assertTrue(h.store.alerts.value.isEmpty())
    }

    @Test
    fun `alerts are validated, published, removed once and audited`() = runTest {
        val h = OperationsHarness()
        h.auth.signIn("CR01", "1357")
        assertEquals(OpResult.Failed(OpError.INVALID_INPUT), h.controlRoom.publishAlert(null, "  ", "Message", AlertSeverity.INFO))
        assertEquals(OpResult.Failed(OpError.NOT_FOUND), h.controlRoom.publishAlert("nope", "Title", "Message", AlertSeverity.INFO))

        val alert = (h.controlRoom.publishAlert("st3", " Diversion ", "ITO flyover closed", AlertSeverity.WARNING) as OpResult.Ok).value
        assertEquals("Diversion", alert.title)
        assertEquals(DataMode.DEMO, alert.mode)
        assertEquals(OpResult.Ok(Unit), h.controlRoom.removeAlert(alert.id))
        assertEquals(OpResult.Failed(OpError.ALREADY_DONE), h.controlRoom.removeAlert(alert.id))

        val actions = h.store.audit.value.map { it.action }
        assertTrue(actions.containsAll(listOf(AuditAction.ALERT_PUBLISHED, AuditAction.ALERT_REMOVED)))
        val entry = h.store.audit.value.first { it.action == AuditAction.ALERT_PUBLISHED }
        assertEquals("CR01", entry.actorId)
        assertEquals(alert.id, entry.targetId)
        assertEquals(h.clock.now, entry.timestampMillis)
    }

    @Test
    fun `routes suspend and resume with last writer wins`() = runTest {
        val h = OperationsHarness()
        h.auth.signIn("CR01", "1357")
        assertEquals(OpResult.Failed(OpError.INVALID_INPUT), h.controlRoom.suspendRoute("st1", "x"))
        assertTrue(h.controlRoom.suspendRoute("st1", "Road closure") is OpResult.Ok)
        assertEquals(OpResult.Failed(OpError.ALREADY_DONE), h.controlRoom.suspendRoute("st1", "Road closure"))

        h.clock.now -= 60_000 // a device clock running behind must not overwrite a newer decision
        assertEquals(OpResult.Failed(OpError.STALE_UPDATE), h.controlRoom.resumeRoute("st1"))
        h.clock.now += 120_000
        assertTrue(h.controlRoom.resumeRoute("st1") is OpResult.Ok)
        assertEquals(false, h.store.routeStatus("st1", DataMode.DEMO)?.suspended)
    }

    @Test
    fun `demo and live records never mix`() = runTest {
        val h = OperationsHarness(DataMode.DEMO)
        h.auth.signIn("CR01", "1357")
        h.controlRoom.publishAlert(null, "Demo alert", "Simulated", AlertSeverity.INFO)
        assertEquals(1, h.store.observeActiveAlerts(DataMode.DEMO).first().size)
        assertTrue(h.store.observeActiveAlerts(DataMode.LIVE).first().isEmpty())
        assertTrue(h.outbox.rows.value.isEmpty())
    }
}
