package com.ncs.nextbus.testing

import com.ncs.nextbus.core.common.TimeSource
import com.ncs.nextbus.core.data.auth.AuditLogger
import com.ncs.nextbus.core.data.auth.LocalAuthRepository
import com.ncs.nextbus.core.data.auth.PinHasher
import com.ncs.nextbus.core.data.auth.Session
import com.ncs.nextbus.core.data.auth.SessionStore
import com.ncs.nextbus.core.data.ops.IdGenerator
import com.ncs.nextbus.core.data.ops.LocalControlRoomRepository
import com.ncs.nextbus.core.data.ops.LocalDriverRepository
import com.ncs.nextbus.core.data.ops.OperationsStore
import com.ncs.nextbus.core.data.ops.StaffCredentials
import com.ncs.nextbus.core.data.repository.AppModeRepository
import com.ncs.nextbus.core.data.sync.OperationsRemote
import com.ncs.nextbus.core.data.sync.OutboxItem
import com.ncs.nextbus.core.data.sync.OutboxStore
import com.ncs.nextbus.core.data.sync.OutboxType
import com.ncs.nextbus.core.data.sync.OutboxWriter
import com.ncs.nextbus.core.data.sync.RemoteResult
import com.ncs.nextbus.core.data.sync.SyncScheduler
import com.ncs.nextbus.core.data.sync.SyncStatusRepository
import com.ncs.nextbus.core.model.AppMode
import com.ncs.nextbus.core.model.AuditEntry
import com.ncs.nextbus.core.model.DataMode
import com.ncs.nextbus.core.model.DelayReport
import com.ncs.nextbus.core.model.LocationFix
import com.ncs.nextbus.core.model.RouteStatus
import com.ncs.nextbus.core.model.ServiceAlert
import com.ncs.nextbus.core.model.ServiceRun
import com.ncs.nextbus.core.model.SimulationSpeed
import com.ncs.nextbus.core.model.StaffAccount
import com.ncs.nextbus.core.model.UserRole
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

class FakeClock(var now: Long = FIXED_NOW) : TimeSource {
    override fun nowMillis(): Long = now
}

class SequentialIds : IdGenerator {
    private var next = 1
    override fun newId(): String = "id-${next++}"
}

class FakeAppModeRepository(initial: AppMode = AppMode()) : AppModeRepository {
    val state = MutableStateFlow(initial)
    override val appMode: Flow<AppMode> = state
    override suspend fun setDataMode(mode: DataMode) = state.update { it.copy(dataMode = mode) }
    override suspend fun setSimulationSpeed(speed: SimulationSpeed) = state.update { it.copy(simulationSpeed = speed) }
}

class FakeSessionStore : SessionStore {
    var session: Session? = null
    override suspend fun read(): Session? = session
    override suspend fun write(session: Session) {
        this.session = session
    }
    override suspend fun clear() {
        session = null
    }
}

/** In-memory [OperationsStore] with the same semantics as the Room implementation. */
class InMemoryOperationsStore : OperationsStore {
    val staffState = MutableStateFlow<Map<String, StaffCredentials>>(emptyMap())
    val assignments = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    val runs = MutableStateFlow<List<ServiceRun>>(emptyList())
    val fixes = MutableStateFlow<List<Pair<String, LocationFix>>>(emptyList())
    val delays = MutableStateFlow<List<DelayReport>>(emptyList())
    val alerts = MutableStateFlow<List<ServiceAlert>>(emptyList())
    val statuses = MutableStateFlow<List<RouteStatus>>(emptyList())
    val audit = MutableStateFlow<List<AuditEntry>>(emptyList())

    fun addStaff(id: String, role: UserRole, pin: String, active: Boolean = true, buses: List<String> = emptyList()) {
        val salt = PinHasher.newSalt()
        val account = StaffAccount(id, "Name $id", role, "+91 11 0000 0000", active, shareContactInSos = false)
        staffState.update { it + (id to StaffCredentials(account, PinHasher.hash(pin, salt), salt)) }
        assignments.update { it + (id to buses) }
    }

    override suspend fun <T> transaction(block: suspend () -> T): T = block()

    override suspend fun credentials(staffId: String) = staffState.value[staffId]
    override suspend fun staff(staffId: String) = staffState.value[staffId]?.account
    override fun observeStaff(staffId: String) = staffState.map { it[staffId]?.account }
    override fun observeConsentingStaff() =
        staffState.map { map -> map.values.map { it.account }.filter { it.shareContactInSos && it.active } }

    override suspend fun setConsent(staffId: String, consent: Boolean) = staffState.update { map ->
        val current = map[staffId] ?: return@update map
        map + (staffId to current.copy(account = current.account.copy(shareContactInSos = consent)))
    }

    override suspend fun assignedBusIds(driverId: String) = assignments.value[driverId].orEmpty()
    override fun observeAssignedBusIds(driverId: String) = assignments.map { it[driverId].orEmpty() }

    override suspend fun run(runId: String) = runs.value.firstOrNull { it.id == runId }
    override suspend fun activeRunForDriver(driverId: String, mode: DataMode) =
        runs.value.firstOrNull { it.driverId == driverId && it.mode == mode && it.isActive }
    override suspend fun activeRunForBus(busId: String, mode: DataMode) =
        runs.value.firstOrNull { it.busId == busId && it.mode == mode && it.isActive }
    override fun observeActiveRunForDriver(driverId: String, mode: DataMode) =
        runs.map { list -> list.firstOrNull { it.driverId == driverId && it.mode == mode && it.isActive } }
    override fun observeActiveRuns(mode: DataMode) = runs.map { list -> list.filter { it.mode == mode && it.isActive } }
    override suspend fun insertRun(run: ServiceRun) = runs.update { it + run }

    override suspend fun endRun(runId: String, endedAtMillis: Long): Boolean {
        val run = run(runId) ?: return false
        if (!run.isActive) return false
        runs.update { list -> list.map { if (it.id == runId) it.copy(endedAtMillis = endedAtMillis) else it } }
        return true
    }

    override suspend fun insertFix(runId: String, fix: LocationFix) = fixes.update { it + (runId to fix) }
    override fun observeLatestFixes(mode: DataMode) = fixes.map { list ->
        val active = runs.value.filter { it.mode == mode && it.isActive }.map { it.id }.toSet()
        list.filter { it.first in active }.groupBy { it.first }.mapValues { (_, v) -> v.last().second }
    }
    override fun observeLatestFix(runId: String) = fixes.map { list -> list.lastOrNull { it.first == runId }?.second }

    override suspend fun insertDelay(report: DelayReport): Boolean {
        if (delays.value.any { it.id == report.id }) return false
        delays.update { it + report }
        return true
    }
    override fun observeDelays(mode: DataMode, limit: Int) =
        delays.map { list -> list.filter { it.mode == mode }.sortedByDescending { it.reportedAtMillis }.take(limit) }
    override fun observeDelaysOfActiveRuns(mode: DataMode) = delays.map { list ->
        val active = runs.value.filter { it.mode == mode && it.isActive }.map { it.id }.toSet()
        list.filter { it.runId in active }
    }
    override fun observeDelaysForRun(runId: String) = delays.map { list -> list.filter { it.runId == runId } }

    override suspend fun insertAlert(alert: ServiceAlert) = alerts.update { it + alert }
    override suspend fun alert(alertId: String) = alerts.value.firstOrNull { it.id == alertId }
    override suspend fun removeAlert(alertId: String, removedAtMillis: Long, removedBy: String): Boolean {
        val alert = alert(alertId) ?: return false
        if (!alert.isActive) return false
        alerts.update { list -> list.map { if (it.id == alertId) it.copy(removedAtMillis = removedAtMillis) else it } }
        return true
    }
    override fun observeActiveAlerts(mode: DataMode) = alerts.map { list -> list.filter { it.mode == mode && it.isActive } }

    override suspend fun routeStatus(routeId: String, mode: DataMode) =
        statuses.value.firstOrNull { it.routeId == routeId && it.mode == mode }
    override suspend fun upsertRouteStatus(status: RouteStatus) = statuses.update { list ->
        list.filterNot { it.routeId == status.routeId && it.mode == status.mode } + status
    }
    override fun observeRouteStatuses(mode: DataMode) = statuses.map { list -> list.filter { it.mode == mode } }

    override suspend fun insertAudit(entry: AuditEntry) = audit.update { it + entry.copy(id = it.size + 1L) }
    override fun observeAudit(limit: Int) = audit.map { it.reversed().take(limit) }
}

class InMemoryOutboxStore : OutboxStore {
    data class Row(val item: OutboxItem, val nextAttemptAtMillis: Long, val rejected: Boolean, val error: String?)

    val rows = MutableStateFlow<List<Row>>(emptyList())
    private var nextId = 1L

    override suspend fun enqueue(key: String, type: OutboxType, payload: String, nowMillis: Long): Boolean {
        if (rows.value.any { it.item.idempotencyKey == key }) return false
        rows.update { it + Row(OutboxItem(nextId++, key, type, payload, nowMillis, 0), nowMillis, false, null) }
        return true
    }

    override suspend fun due(nowMillis: Long, limit: Int) =
        rows.value.filter { !it.rejected && it.nextAttemptAtMillis <= nowMillis }.map { it.item }.take(limit)

    override suspend fun delete(id: Long) = rows.update { list -> list.filterNot { it.item.id == id } }

    override suspend fun markRetry(id: Long, nextAttemptAtMillis: Long, error: String?) = rows.update { list ->
        list.map { if (it.item.id == id) it.copy(item = it.item.copy(attempts = it.item.attempts + 1), nextAttemptAtMillis = nextAttemptAtMillis, error = error) else it }
    }

    override suspend fun markRejected(id: Long, error: String?) = rows.update { list ->
        list.map { if (it.item.id == id) it.copy(rejected = true, error = error) else it }
    }

    override suspend fun prune(type: OutboxType, olderThanMillis: Long) = rows.update { list ->
        list.filterNot { it.item.type == type && !it.rejected && it.item.createdAtMillis < olderThanMillis }
    }

    override fun observePendingCount() = rows.map { list -> list.count { !it.rejected } }
    override fun observeRejectedCount() = rows.map { list -> list.count { it.rejected } }
}

class FakeRemote(var configured: Boolean = true) : OperationsRemote {
    val responses = ArrayDeque<RemoteResult>()
    val sent = mutableListOf<String>()
    override val isConfigured: Boolean get() = configured
    override suspend fun send(item: OutboxItem): RemoteResult {
        sent += item.idempotencyKey
        return responses.removeFirstOrNull() ?: RemoteResult.Accepted
    }
}

class CountingSyncScheduler : SyncScheduler {
    var requests = 0
    override fun requestSync() {
        requests++
    }
}

/** Wires the real auth, driver and control-room repositories over in-memory stores. */
class OperationsHarness(mode: DataMode = DataMode.DEMO) {
    val clock = FakeClock()
    val store = InMemoryOperationsStore()
    val outbox = InMemoryOutboxStore()
    val sessions = FakeSessionStore()
    val appMode = FakeAppModeRepository(AppMode(dataMode = mode))
    val scheduler = CountingSyncScheduler()
    val remote = FakeRemote(configured = false)
    val audit = AuditLogger(store, appMode, clock)
    val auth = LocalAuthRepository(store, sessions, audit, clock)
    private val writer = OutboxWriter(outbox, scheduler, clock)
    val transit = FakeTransitRepository()

    val driver = LocalDriverRepository(
        store, auth, audit, writer, transit, appMode, SyncStatusRepository(outbox, remote), clock, SequentialIds(),
    )
    val controlRoom = LocalControlRoomRepository(store, auth, audit, writer, transit, appMode, clock, SequentialIds())

    /** First two buses of route ST1, assigned to driver D101; D102 shares the first one. */
    val bus1 = seedNetwork.buses.first { it.routeId == "st1" }.id
    val bus2 = seedNetwork.buses.filter { it.routeId == "st1" }[1].id
    val otherRouteBus = seedNetwork.buses.first { it.routeId == "st2" }.id

    init {
        store.addStaff("D101", UserRole.DRIVER, "2468", buses = listOf(bus1, bus2))
        store.addStaff("D102", UserRole.DRIVER, "2468", buses = listOf(bus1))
        store.addStaff("D199", UserRole.DRIVER, "2468", active = false)
        store.addStaff("CR01", UserRole.CONTROL_ROOM, "1357")
    }
}

class FakeServiceInfoRepository : com.ncs.nextbus.core.data.ops.ServiceInfoRepository {
    val alerts = MutableStateFlow<List<ServiceAlert>>(emptyList())
    val statuses = MutableStateFlow<Map<String, RouteStatus>>(emptyMap())
    override val activeAlerts: Flow<List<ServiceAlert>> = alerts
    override val routeStatuses: Flow<Map<String, RouteStatus>> = statuses
}
