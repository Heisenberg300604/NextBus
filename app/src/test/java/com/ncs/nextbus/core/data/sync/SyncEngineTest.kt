package com.ncs.nextbus.core.data.sync

import com.ncs.nextbus.testing.FakeClock
import com.ncs.nextbus.testing.FakeRemote
import com.ncs.nextbus.testing.InMemoryOutboxStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncEngineTest {
    private val clock = FakeClock()
    private val outbox = InMemoryOutboxStore()
    private val remote = FakeRemote()
    private val engine = SyncEngine(outbox, remote, clock)

    private suspend fun queue(vararg keys: String) = keys.forEach { outbox.enqueue(it, OutboxType.DELAY_REPORTED, "{}", clock.now) }

    @Test
    fun `nothing is sent or dropped without a configured backend`() = runTest {
        queue("a")
        remote.configured = false
        assertEquals(SyncOutcome.NOT_CONFIGURED, engine.syncNow())
        assertTrue(remote.sent.isEmpty())
        assertEquals(1, outbox.rows.value.size)
    }

    @Test
    fun `the same idempotency key is queued once`() = runTest {
        assertTrue(outbox.enqueue("k", OutboxType.LOCATION, "{}", clock.now))
        assertFalse(outbox.enqueue("k", OutboxType.LOCATION, "{}", clock.now))
    }

    @Test
    fun `accepted and duplicate items are removed in order`() = runTest {
        queue("a", "b")
        remote.responses += RemoteResult.Accepted
        remote.responses += RemoteResult.Duplicate
        assertEquals(SyncOutcome.DONE, engine.syncNow())
        assertEquals(listOf("a", "b"), remote.sent)
        assertTrue(outbox.rows.value.isEmpty())
    }

    @Test
    fun `a retryable failure keeps the item, backs off, and blocks later items`() = runTest {
        queue("a", "b")
        remote.responses += RemoteResult.Retry("offline")
        assertEquals(SyncOutcome.RETRY_LATER, engine.syncNow())
        assertEquals(listOf("a"), remote.sent)
        val row = outbox.rows.value.first()
        assertEquals(1, row.item.attempts)
        assertEquals(clock.now + SyncEngine.backoffMillis(0), row.nextAttemptAtMillis)

        clock.now = row.nextAttemptAtMillis
        assertEquals(SyncOutcome.DONE, engine.syncNow())
        assertEquals(listOf("a", "a", "b"), remote.sent)
    }

    @Test
    fun `rejected items are kept for review, not silently dropped`() = runTest {
        queue("bad", "good")
        remote.responses += RemoteResult.Rejected("validation")
        assertEquals(SyncOutcome.DONE, engine.syncNow())
        assertEquals(1, outbox.rows.value.size)
        assertTrue(outbox.rows.value.single().rejected)
    }

    @Test
    fun `backoff grows and is capped`() {
        assertTrue(SyncEngine.backoffMillis(1) > SyncEngine.backoffMillis(0))
        assertEquals(30 * 60_000L, SyncEngine.backoffMillis(20))
    }
}
