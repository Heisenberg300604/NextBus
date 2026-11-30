package com.ncs.nextbus.core.data.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.ncs.nextbus.core.common.TimeSource
import com.ncs.nextbus.core.data.database.NextBusDatabase
import com.ncs.nextbus.core.data.database.OutboxEntity
import com.ncs.nextbus.core.model.SyncStatus
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

// ── Outbox items ─────────────────────────────────────────────────────────────────────────────────

enum class OutboxType { RUN_STARTED, RUN_ENDED, LOCATION, DELAY_REPORTED, ALERT_PUBLISHED, ALERT_REMOVED, ROUTE_STATUS }

data class OutboxItem(
    val id: Long,
    val idempotencyKey: String,
    val type: OutboxType,
    val payload: String,
    val createdAtMillis: Long,
    val attempts: Int,
)

/** Wire payloads. Kept separate from the domain model so the API contract can evolve on its own. */
@Serializable
data class RunPayload(
    val runId: String,
    val busId: String,
    val routeId: String,
    val direction: String,
    val driverId: String,
    val atMillis: Long,
)

@Serializable
data class LocationPayload(
    val runId: String,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float?,
    val speedMetersPerSecond: Float?,
    val bearingDegrees: Float?,
    val recordedAtMillis: Long,
)

@Serializable
data class DelayPayload(
    val reportId: String,
    val runId: String,
    val busId: String,
    val routeId: String,
    val minutes: Int,
    val reason: String,
    val note: String,
    val reportedAtMillis: Long,
)

@Serializable
data class AlertPayload(
    val alertId: String,
    val routeId: String?,
    val title: String,
    val message: String,
    val severity: String,
    val actorId: String,
    val atMillis: Long,
)

@Serializable
data class RouteStatusPayload(
    val routeId: String,
    val suspended: Boolean,
    val reason: String,
    val actorId: String,
    val updatedAtMillis: Long,
)

internal val syncJson = Json { encodeDefaults = true }

// ── Storage ──────────────────────────────────────────────────────────────────────────────────────

interface OutboxStore {
    /** Returns false when an item with the same idempotency key is already queued. */
    suspend fun enqueue(key: String, type: OutboxType, payload: String, nowMillis: Long): Boolean
    suspend fun due(nowMillis: Long, limit: Int): List<OutboxItem>
    suspend fun delete(id: Long)
    suspend fun markRetry(id: Long, nextAttemptAtMillis: Long, error: String?)
    suspend fun markRejected(id: Long, error: String?)
    suspend fun prune(type: OutboxType, olderThanMillis: Long)
    fun observePendingCount(): Flow<Int>
    fun observeRejectedCount(): Flow<Int>
}

@Singleton
class RoomOutboxStore @Inject constructor(private val database: NextBusDatabase) : OutboxStore {
    private val dao get() = database.outboxDao()

    override suspend fun enqueue(key: String, type: OutboxType, payload: String, nowMillis: Long): Boolean =
        dao.insert(
            OutboxEntity(
                idempotencyKey = key,
                type = type.name,
                payload = payload,
                createdAtMillis = nowMillis,
                nextAttemptAtMillis = nowMillis,
                state = STATE_PENDING,
            ),
        ) != -1L

    override suspend fun due(nowMillis: Long, limit: Int): List<OutboxItem> = dao.due(nowMillis, limit).mapNotNull { e ->
        val type = runCatching { OutboxType.valueOf(e.type) }.getOrNull() ?: return@mapNotNull null
        OutboxItem(e.id, e.idempotencyKey, type, e.payload, e.createdAtMillis, e.attempts)
    }

    override suspend fun delete(id: Long) = dao.delete(id)
    override suspend fun markRetry(id: Long, nextAttemptAtMillis: Long, error: String?) = dao.markRetry(id, nextAttemptAtMillis, error)
    override suspend fun markRejected(id: Long, error: String?) = dao.markRejected(id, error)
    override suspend fun prune(type: OutboxType, olderThanMillis: Long) = dao.prune(type.name, olderThanMillis)
    override fun observePendingCount(): Flow<Int> = dao.observePendingCount()
    override fun observeRejectedCount(): Flow<Int> = dao.observeRejectedCount()

    private companion object {
        const val STATE_PENDING = "PENDING"
    }
}

// ── Remote ───────────────────────────────────────────────────────────────────────────────────────

sealed interface RemoteResult {
    /** Stored by the server. */
    data object Accepted : RemoteResult

    /** The server already has this idempotency key: treated as success. */
    data object Duplicate : RemoteResult

    /** Network or server trouble: keep the item and try again later. */
    data class Retry(val message: String) : RemoteResult

    /** The server refused the item for good (e.g. validation). Kept and surfaced, never silently dropped. */
    data class Rejected(val message: String) : RemoteResult
}

/** The operations API of a future backend. */
interface OperationsRemote {
    val isConfigured: Boolean
    suspend fun send(item: OutboxItem): RemoteResult
}

/**
 * Bound while SmartTransit runs without a backend. Nothing is uploaded and nothing pretends to be:
 * queued items stay on the device and the UI says "Not uploaded: no server configured".
 */
class UnconfiguredOperationsRemote @Inject constructor() : OperationsRemote {
    override val isConfigured: Boolean = false
    override suspend fun send(item: OutboxItem): RemoteResult = RemoteResult.Retry("No server configured")
}

// ── Engine ───────────────────────────────────────────────────────────────────────────────────────

enum class SyncOutcome { NOT_CONFIGURED, DONE, RETRY_LATER }

/**
 * Drains the outbox in insertion order. Items are deleted only after the server accepts them (or says
 * it already has them), so a crash mid-upload just re-sends the same idempotency key.
 */
class SyncEngine @Inject constructor(
    private val outbox: OutboxStore,
    private val remote: OperationsRemote,
    private val timeSource: TimeSource,
) {
    suspend fun syncNow(): SyncOutcome {
        if (!remote.isConfigured) return SyncOutcome.NOT_CONFIGURED
        while (true) {
            val batch = outbox.due(timeSource.nowMillis(), BATCH_SIZE)
            if (batch.isEmpty()) return SyncOutcome.DONE
            for (item in batch) {
                val result = runCatching { remote.send(item) }
                    .getOrElse { RemoteResult.Retry(it.message ?: it.javaClass.simpleName) }
                when (result) {
                    RemoteResult.Accepted, RemoteResult.Duplicate -> outbox.delete(item.id)
                    is RemoteResult.Rejected -> {
                        Timber.w("Outbox item %s rejected: %s", item.idempotencyKey, result.message)
                        outbox.markRejected(item.id, result.message)
                    }
                    is RemoteResult.Retry -> {
                        // Stop here so later items never overtake an earlier one (e.g. run end before run start).
                        outbox.markRetry(item.id, timeSource.nowMillis() + backoffMillis(item.attempts), result.message)
                        return SyncOutcome.RETRY_LATER
                    }
                }
            }
        }
    }

    companion object {
        const val BATCH_SIZE = 50
        private const val BASE_BACKOFF_MILLIS = 30_000L
        private const val MAX_BACKOFF_MILLIS = 30 * 60_000L

        fun backoffMillis(attempts: Int): Long =
            min(MAX_BACKOFF_MILLIS, BASE_BACKOFF_MILLIS shl attempts.coerceIn(0, 10))
    }
}

interface SyncScheduler {
    fun requestSync()
}

@Singleton
class WorkManagerSyncScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val remote: OperationsRemote,
) : SyncScheduler {
    override fun requestSync() {
        if (!remote.isConfigured) return
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    companion object {
        const val WORK_NAME = "operations-sync"
    }
}

@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val syncEngine: SyncEngine,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = when (syncEngine.syncNow()) {
        SyncOutcome.NOT_CONFIGURED, SyncOutcome.DONE -> Result.success()
        SyncOutcome.RETRY_LATER -> Result.retry()
    }
}

/** Queues operational changes for upload. Only Live-mode records are ever queued: demo data stays local. */
@Singleton
class OutboxWriter @Inject constructor(
    private val outbox: OutboxStore,
    private val scheduler: SyncScheduler,
    private val timeSource: TimeSource,
) {
    suspend fun enqueue(key: String, type: OutboxType, payload: String) {
        val now = timeSource.nowMillis()
        if (type == OutboxType.LOCATION) outbox.prune(OutboxType.LOCATION, now - LOCATION_RETENTION_MILLIS)
        outbox.enqueue(key, type, payload, now)
    }

    /** Call after the surrounding transaction commits. */
    fun requestSync() = scheduler.requestSync()

    companion object {
        /** Old positions are useless to a live feed; unsent ones are pruned after a day. */
        const val LOCATION_RETENTION_MILLIS = 24 * 60 * 60_000L
    }
}

class SyncStatusRepository @Inject constructor(
    private val outbox: OutboxStore,
    private val remote: OperationsRemote,
) {
    val status: Flow<SyncStatus> = combine(outbox.observePendingCount(), outbox.observeRejectedCount()) { pending, rejected ->
        SyncStatus(pending = pending, rejected = rejected, backendConfigured = remote.isConfigured)
    }
}
