package com.ncs.nextbus.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ncs.nextbus.core.data.database.NextBusDatabase
import com.ncs.nextbus.core.data.ops.RoomOperationsStore
import com.ncs.nextbus.core.data.repository.StaffSeeder
import kotlinx.coroutines.Dispatchers
import com.ncs.nextbus.core.data.sync.OutboxType
import com.ncs.nextbus.core.data.sync.RoomOutboxStore
import com.ncs.nextbus.core.model.AlertSeverity
import com.ncs.nextbus.core.model.DataMode
import com.ncs.nextbus.core.model.DelayReason
import com.ncs.nextbus.core.model.DelayReport
import com.ncs.nextbus.core.model.Direction
import com.ncs.nextbus.core.model.GeoPoint
import com.ncs.nextbus.core.model.LocationFix
import com.ncs.nextbus.core.model.ServiceAlert
import com.ncs.nextbus.core.model.ServiceRun
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the real Room queries behind the operations and outbox stores. */
@RunWith(AndroidJUnit4::class)
class OperationsStoreTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), NextBusDatabase::class.java).build()
    private val store = RoomOperationsStore(db, StaffSeeder(db, Dispatchers.IO))
    private val outbox = RoomOutboxStore(db)

    @After
    fun close() = db.close()

    private fun run(id: String, bus: String, mode: DataMode = DataMode.LIVE) =
        ServiceRun(id, mode, bus, "st1", Direction.OUTBOUND, "D101", 1_000, null)

    @Test
    fun runsEndOnceAndModesStaySeparate() = runTest {
        store.insertRun(run("r1", "b1"))
        store.insertRun(run("r2", "b2", DataMode.DEMO))
        assertEquals(listOf("r1"), store.observeActiveRuns(DataMode.LIVE).first().map { it.id })
        assertEquals("r1", store.activeRunForBus("b1", DataMode.LIVE)?.id)
        assertNull(store.activeRunForBus("b1", DataMode.DEMO))
        assertTrue(store.endRun("r1", 2_000))
        assertFalse(store.endRun("r1", 3_000))
        assertTrue(store.observeActiveRuns(DataMode.LIVE).first().isEmpty())
    }

    @Test
    fun latestFixPerActiveRun() = runTest {
        store.insertRun(run("r1", "b1"))
        store.insertFix("r1", LocationFix(GeoPoint(28.0, 77.0), 5f, null, null, 10))
        store.insertFix("r1", LocationFix(GeoPoint(28.1, 77.1), 5f, null, null, 20))
        val latest = store.observeLatestFixes(DataMode.LIVE).first()
        assertEquals(20L, latest.getValue("r1").recordedAtMillis)
    }

    @Test
    fun delayReportsAreIdempotentAndFollowActiveRuns() = runTest {
        store.insertRun(run("r1", "b1"))
        val report = DelayReport("req-1", DataMode.LIVE, "r1", "b1", "st1", "D101", 10, DelayReason.TRAFFIC, "", 100)
        assertTrue(store.insertDelay(report))
        assertFalse(store.insertDelay(report.copy(minutes = 30)))
        assertEquals(10, store.observeDelaysOfActiveRuns(DataMode.LIVE).first().single().minutes)
        store.endRun("r1", 200)
        assertTrue(store.observeDelaysOfActiveRuns(DataMode.LIVE).first().isEmpty())
        assertEquals(1, store.observeDelays(DataMode.LIVE, 10).first().size)
    }

    @Test
    fun alertsAreTombstoned() = runTest {
        store.insertAlert(ServiceAlert("a1", DataMode.DEMO, null, "Title", "Message", AlertSeverity.INFO, "CR01", 1, null))
        assertEquals(1, store.observeActiveAlerts(DataMode.DEMO).first().size)
        assertTrue(store.removeAlert("a1", 2, "CR01"))
        assertFalse(store.removeAlert("a1", 3, "CR01"))
        assertTrue(store.observeActiveAlerts(DataMode.DEMO).first().isEmpty())
        assertEquals(2L, store.alert("a1")?.removedAtMillis)
    }

    @Test
    fun outboxKeepsOrderAndUniqueKeys() = runTest {
        assertTrue(outbox.enqueue("k1", OutboxType.RUN_STARTED, "{}", 10))
        assertFalse(outbox.enqueue("k1", OutboxType.RUN_STARTED, "{}", 11))
        assertTrue(outbox.enqueue("k2", OutboxType.LOCATION, "{}", 12))
        assertEquals(listOf("k1", "k2"), outbox.due(100, 10).map { it.idempotencyKey })
        val first = outbox.due(100, 10).first()
        outbox.markRetry(first.id, 500, "offline")
        assertEquals(listOf("k2"), outbox.due(100, 10).map { it.idempotencyKey })
        outbox.prune(OutboxType.LOCATION, 13)
        assertTrue(outbox.due(100, 10).isEmpty())
        assertEquals(1, outbox.observePendingCount().first())
    }
}
