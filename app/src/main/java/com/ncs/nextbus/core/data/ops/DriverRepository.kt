package com.ncs.nextbus.core.data.ops

import com.ncs.nextbus.core.common.TimeSource
import com.ncs.nextbus.core.data.auth.AuditLogger
import com.ncs.nextbus.core.data.auth.AuthRepository
import com.ncs.nextbus.core.data.repository.AppModeRepository
import com.ncs.nextbus.core.data.repository.TransitRepository
import com.ncs.nextbus.core.data.sync.DelayPayload
import com.ncs.nextbus.core.data.sync.LocationPayload
import com.ncs.nextbus.core.data.sync.OutboxType
import com.ncs.nextbus.core.data.sync.OutboxWriter
import com.ncs.nextbus.core.data.sync.RunPayload
import com.ncs.nextbus.core.data.sync.SyncStatusRepository
import com.ncs.nextbus.core.data.sync.syncJson
import com.ncs.nextbus.core.model.AuditAction
import com.ncs.nextbus.core.model.Bus
import com.ncs.nextbus.core.model.DataMode
import com.ncs.nextbus.core.model.DelayOptions
import com.ncs.nextbus.core.model.DelayReason
import com.ncs.nextbus.core.model.DelayReport
import com.ncs.nextbus.core.model.Direction
import com.ncs.nextbus.core.model.LocationFix
import com.ncs.nextbus.core.model.OpError
import com.ncs.nextbus.core.model.OpResult
import com.ncs.nextbus.core.model.Permission
import com.ncs.nextbus.core.model.Principal
import com.ncs.nextbus.core.model.RolePolicy
import com.ncs.nextbus.core.model.Route
import com.ncs.nextbus.core.model.ServiceRun
import com.ncs.nextbus.core.model.StaffAccount
import com.ncs.nextbus.core.model.SyncStatus
import com.ncs.nextbus.core.model.TransitNetwork
import com.ncs.nextbus.core.model.UserRole
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import javax.inject.Inject
import javax.inject.Singleton

/** Generates ids for new records. */
fun interface IdGenerator {
    fun newId(): String
}

class UuidGenerator @Inject constructor() : IdGenerator {
    override fun newId(): String = java.util.UUID.randomUUID().toString()
}

data class DriverBus(val bus: Bus, val route: Route, val routeSuspended: Boolean)

data class ActiveRunInfo(
    val run: ServiceRun,
    val bus: Bus,
    val route: Route,
    val latestFix: LocationFix?,
    val delays: List<DelayReport>,
)

data class DriverDashboard(
    val driver: StaffAccount,
    val mode: DataMode,
    val assignedBuses: List<DriverBus>,
    val activeRun: ActiveRunInfo?,
    val syncStatus: SyncStatus,
)

interface DriverRepository {
    /** [OpResult.Failed] when the current user is not a signed-in driver. */
    fun observeDashboard(): Flow<OpResult<DriverDashboard>>
    suspend fun startRun(busId: String, direction: Direction): OpResult<ServiceRun>
    suspend fun endRun(): OpResult<ServiceRun>

    /** [requestId] is generated once per submission; resubmitting the same id never creates a duplicate. */
    suspend fun reportDelay(minutes: Int, reason: DelayReason, note: String, requestId: String): OpResult<DelayReport>
    suspend fun recordFix(runId: String, fix: LocationFix): OpResult<Unit>
    suspend fun setShareContactConsent(consent: Boolean): OpResult<Unit>

    /** The signed-in driver's active Live run, used to resume GPS tracking after a restart. */
    suspend fun activeLiveRun(): ServiceRun?
}

@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class LocalDriverRepository @Inject constructor(
    private val store: OperationsStore,
    private val auth: AuthRepository,
    private val auditLogger: AuditLogger,
    private val outbox: OutboxWriter,
    private val transitRepository: TransitRepository,
    private val appModeRepository: AppModeRepository,
    private val syncStatusRepository: SyncStatusRepository,
    private val timeSource: TimeSource,
    private val ids: IdGenerator,
) : DriverRepository {

    override fun observeDashboard(): Flow<OpResult<DriverDashboard>> = auth.principal.flatMapLatest { principal ->
        if (principal !is Principal.Staff) return@flatMapLatest flowOf(OpResult.Failed(OpError.NOT_SIGNED_IN))
        if (!RolePolicy.allows(principal.role, Permission.VIEW_DRIVER_CONSOLE)) {
            return@flatMapLatest flowOf(OpResult.Failed(OpError.FORBIDDEN))
        }
        val driverId = principal.accountId
        val activeRun = combine(
            store.observeActiveRunForDriver(driverId, DataMode.DEMO),
            store.observeActiveRunForDriver(driverId, DataMode.LIVE),
        ) { demo, live -> live ?: demo }

        val base = combine(
            appModeRepository.appMode,
            transitRepository.observeNetwork(),
            store.observeStaff(driverId),
            store.observeAssignedBusIds(driverId),
            syncStatusRepository.status,
        ) { mode, network, staff, busIds, sync -> Base(mode.dataMode, network, staff, busIds, sync) }

        combine(base, activeRun) { b, run -> b to run }.flatMapLatest { (b, run) ->
            val staff = b.staff ?: return@flatMapLatest flowOf(OpResult.Failed(OpError.NOT_SIGNED_IN))
            store.observeRouteStatuses(b.mode).flatMapLatest { statuses ->
                val suspended = statuses.filter { it.suspended }.map { it.routeId }.toSet()
                val buses = b.busIds.mapNotNull { id ->
                    val bus = b.network.busesById[id] ?: return@mapNotNull null
                    val route = b.network.routesById[bus.routeId] ?: return@mapNotNull null
                    DriverBus(bus, route, route.id in suspended)
                }
                val runBus = run?.let { b.network.busesById[it.busId] }
                val runRoute = run?.let { b.network.routesById[it.routeId] }
                if (run == null || runBus == null || runRoute == null) {
                    flowOf(OpResult.Ok(DriverDashboard(staff, b.mode, buses, null, b.sync)))
                } else {
                    combine(store.observeLatestFix(run.id), store.observeDelaysForRun(run.id)) { fix, delays ->
                        OpResult.Ok(
                            DriverDashboard(staff, b.mode, buses, ActiveRunInfo(run, runBus, runRoute, fix, delays), b.sync),
                        )
                    }
                }
            }
        }
    }

    private data class Base(
        val mode: DataMode,
        val network: TransitNetwork,
        val staff: StaffAccount?,
        val busIds: List<String>,
        val sync: SyncStatus,
    )

    override suspend fun startRun(busId: String, direction: Direction): OpResult<ServiceRun> {
        val staff = when (val auth = auth.authorize(Permission.START_SERVICE_RUN)) {
            is OpResult.Failed -> return auth
            is OpResult.Ok -> auth.value
        }
        val mode = appModeRepository.current().dataMode
        val network = transitRepository.getNetwork()
        val bus = network.busesById[busId] ?: return OpResult.Failed(OpError.NOT_FOUND)
        val route = network.routesById[bus.routeId] ?: return OpResult.Failed(OpError.NOT_FOUND)
        if (busId !in store.assignedBusIds(staff.accountId)) return OpResult.Failed(OpError.BUS_NOT_ASSIGNED)

        val result = store.transaction<OpResult<ServiceRun>> {
            if (store.routeStatus(route.id, mode)?.suspended == true) return@transaction OpResult.Failed(OpError.ROUTE_SUSPENDED)
            if (activeRunOf(staff.accountId) != null) return@transaction OpResult.Failed(OpError.DRIVER_ALREADY_ON_RUN)
            if (store.activeRunForBus(busId, mode) != null) return@transaction OpResult.Failed(OpError.BUS_ALREADY_IN_SERVICE)

            val run = ServiceRun(
                id = ids.newId(),
                mode = mode,
                busId = busId,
                routeId = route.id,
                direction = direction,
                driverId = staff.accountId,
                startedAtMillis = timeSource.nowMillis(),
                endedAtMillis = null,
            )
            store.insertRun(run)
            auditLogger.log(staff.accountId, UserRole.DRIVER, AuditAction.RUN_STARTED, "service_run", run.id, "${route.number} ${bus.registration}")
            if (mode == DataMode.LIVE) {
                outbox.enqueue("run-start:${run.id}", OutboxType.RUN_STARTED, syncJson.encodeToString(run.toPayload(run.startedAtMillis)))
            }
            OpResult.Ok(run)
        }
        if (result is OpResult.Ok && mode == DataMode.LIVE) outbox.requestSync()
        return result
    }

    override suspend fun endRun(): OpResult<ServiceRun> {
        val staff = when (val auth = auth.authorize(Permission.END_SERVICE_RUN)) {
            is OpResult.Failed -> return auth
            is OpResult.Ok -> auth.value
        }
        val result = store.transaction<OpResult<ServiceRun>> {
            val run = activeRunOf(staff.accountId) ?: return@transaction OpResult.Failed(OpError.NO_ACTIVE_RUN)
            val now = timeSource.nowMillis()
            if (!store.endRun(run.id, now)) return@transaction OpResult.Failed(OpError.ALREADY_DONE)
            auditLogger.log(staff.accountId, UserRole.DRIVER, AuditAction.RUN_ENDED, "service_run", run.id)
            if (run.mode == DataMode.LIVE) {
                outbox.enqueue("run-end:${run.id}", OutboxType.RUN_ENDED, syncJson.encodeToString(run.toPayload(now)))
            }
            OpResult.Ok(run.copy(endedAtMillis = now))
        }
        if (result is OpResult.Ok && result.value.mode == DataMode.LIVE) outbox.requestSync()
        return result
    }

    override suspend fun reportDelay(minutes: Int, reason: DelayReason, note: String, requestId: String): OpResult<DelayReport> {
        val staff = when (val auth = auth.authorize(Permission.REPORT_DELAY)) {
            is OpResult.Failed -> return auth
            is OpResult.Ok -> auth.value
        }
        if (minutes !in DelayOptions.MINUTES) return OpResult.Failed(OpError.INVALID_DELAY)
        val cleanNote = note.trim()
        if (cleanNote.length > DelayOptions.MAX_NOTE_LENGTH) return OpResult.Failed(OpError.INVALID_INPUT)
        if (requestId.isBlank() || requestId.length > MAX_REQUEST_ID_LENGTH) return OpResult.Failed(OpError.INVALID_INPUT)

        var inserted = false
        val result = store.transaction<OpResult<DelayReport>> {
            val run = activeRunOf(staff.accountId) ?: return@transaction OpResult.Failed(OpError.NO_ACTIVE_RUN)
            val report = DelayReport(
                id = requestId,
                mode = run.mode,
                runId = run.id,
                busId = run.busId,
                routeId = run.routeId,
                driverId = staff.accountId,
                minutes = minutes,
                reason = reason,
                note = cleanNote,
                reportedAtMillis = timeSource.nowMillis(),
            )
            inserted = store.insertDelay(report)
            if (inserted) {
                auditLogger.log(staff.accountId, UserRole.DRIVER, AuditAction.DELAY_REPORTED, "service_run", run.id, "$minutes min, ${reason.name}")
                if (run.mode == DataMode.LIVE) {
                    outbox.enqueue("delay:${report.id}", OutboxType.DELAY_REPORTED, syncJson.encodeToString(report.toPayload()))
                }
            }
            OpResult.Ok(report)
        }
        if (inserted && result is OpResult.Ok && result.value.mode == DataMode.LIVE) outbox.requestSync()
        return result
    }

    override suspend fun recordFix(runId: String, fix: LocationFix): OpResult<Unit> {
        val staff = when (val auth = auth.authorize(Permission.RECORD_RUN_LOCATION)) {
            is OpResult.Failed -> return auth
            is OpResult.Ok -> auth.value
        }
        val run = store.run(runId) ?: return OpResult.Failed(OpError.NOT_FOUND)
        if (run.driverId != staff.accountId) return OpResult.Failed(OpError.RUN_NOT_OWNED)
        if (!run.isActive) return OpResult.Failed(OpError.NO_ACTIVE_RUN)
        // GPS is only ever collected for Live runs; demo runs follow the simulator.
        if (run.mode != DataMode.LIVE) return OpResult.Failed(OpError.INVALID_INPUT)
        if (!fix.isPlausible()) return OpResult.Failed(OpError.INVALID_INPUT)

        store.transaction {
            store.insertFix(runId, fix)
            outbox.enqueue("loc:$runId:${fix.recordedAtMillis}", OutboxType.LOCATION, syncJson.encodeToString(fix.toPayload(runId)))
        }
        outbox.requestSync()
        return OpResult.Ok(Unit)
    }

    override suspend fun setShareContactConsent(consent: Boolean): OpResult<Unit> {
        val staff = when (val auth = auth.authorize(Permission.MANAGE_OWN_CONSENT)) {
            is OpResult.Failed -> return auth
            is OpResult.Ok -> auth.value
        }
        store.transaction {
            store.setConsent(staff.accountId, consent)
            auditLogger.log(staff.accountId, UserRole.DRIVER, AuditAction.CONSENT_CHANGED, "staff", staff.accountId, if (consent) "share" else "hide")
        }
        return OpResult.Ok(Unit)
    }

    override suspend fun activeLiveRun(): ServiceRun? {
        val principal = auth.currentPrincipal() as? Principal.Staff ?: return null
        if (principal.role != UserRole.DRIVER) return null
        return store.activeRunForDriver(principal.accountId, DataMode.LIVE)
    }

    /** A driver can only ever have one active run, whichever mode it was started in. */
    private suspend fun activeRunOf(driverId: String): ServiceRun? =
        store.activeRunForDriver(driverId, DataMode.LIVE) ?: store.activeRunForDriver(driverId, DataMode.DEMO)

    private fun ServiceRun.toPayload(atMillis: Long) =
        RunPayload(id, busId, routeId, direction.name, driverId, atMillis)

    private fun DelayReport.toPayload() =
        DelayPayload(id, runId, busId, routeId, minutes, reason.name, note, reportedAtMillis)

    private fun LocationFix.toPayload(runId: String) = LocationPayload(
        runId, point.latitude, point.longitude, accuracyMeters, speedMetersPerSecond, bearingDegrees, recordedAtMillis,
    )

    private fun LocationFix.isPlausible(): Boolean =
        point.latitude in -90.0..90.0 && point.longitude in -180.0..180.0 &&
            (accuracyMeters == null || accuracyMeters in 0f..MAX_ACCURACY_METERS) &&
            recordedAtMillis <= timeSource.nowMillis() + CLOCK_SKEW_MILLIS

    companion object {
        const val MAX_REQUEST_ID_LENGTH = 64
        const val MAX_ACCURACY_METERS = 500f
        const val CLOCK_SKEW_MILLIS = 60_000L
    }
}
