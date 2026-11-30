package com.ncs.nextbus.core.data.ops

import com.ncs.nextbus.core.common.TimeSource
import com.ncs.nextbus.core.data.auth.AuditLogger
import com.ncs.nextbus.core.data.auth.AuthRepository
import com.ncs.nextbus.core.data.repository.AppModeRepository
import com.ncs.nextbus.core.data.repository.TransitRepository
import com.ncs.nextbus.core.data.sync.AlertPayload
import com.ncs.nextbus.core.data.sync.OutboxType
import com.ncs.nextbus.core.data.sync.OutboxWriter
import com.ncs.nextbus.core.data.sync.RouteStatusPayload
import com.ncs.nextbus.core.data.sync.syncJson
import com.ncs.nextbus.core.model.AlertSeverity
import com.ncs.nextbus.core.model.AuditAction
import com.ncs.nextbus.core.model.AuditEntry
import com.ncs.nextbus.core.model.DataMode
import com.ncs.nextbus.core.model.DelayReport
import com.ncs.nextbus.core.model.OpError
import com.ncs.nextbus.core.model.OpResult
import com.ncs.nextbus.core.model.Permission
import com.ncs.nextbus.core.model.Principal
import com.ncs.nextbus.core.model.RolePolicy
import com.ncs.nextbus.core.model.RouteStatus
import com.ncs.nextbus.core.model.ServiceAlert
import com.ncs.nextbus.core.model.ServiceRun
import com.ncs.nextbus.core.model.UserRole
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** Alerts and route status, as every user (including anonymous passengers) sees them in the current mode. */
interface ServiceInfoRepository {
    val activeAlerts: Flow<List<ServiceAlert>>
    val routeStatuses: Flow<Map<String, RouteStatus>>
}

@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class LocalServiceInfoRepository @Inject constructor(
    private val store: OperationsStore,
    appModeRepository: AppModeRepository,
) : ServiceInfoRepository {
    override val activeAlerts: Flow<List<ServiceAlert>> =
        appModeRepository.appMode.flatMapLatest { store.observeActiveAlerts(it.dataMode) }

    override val routeStatuses: Flow<Map<String, RouteStatus>> =
        appModeRepository.appMode.flatMapLatest { mode ->
            store.observeRouteStatuses(mode.dataMode).map { list -> list.associateBy { it.routeId } }
        }
}

interface ControlRoomRepository {
    /** Ok while the current user may open the control room. */
    fun observeAccess(): Flow<OpResult<Principal.Staff>>
    fun observeAudit(limit: Int = DEFAULT_LIMIT): Flow<OpResult<List<AuditEntry>>>
    fun observeDelayFeed(limit: Int = DEFAULT_LIMIT): Flow<OpResult<List<DelayReport>>>
    fun observeActiveRuns(): Flow<OpResult<List<ServiceRun>>>
    suspend fun publishAlert(routeId: String?, title: String, message: String, severity: AlertSeverity): OpResult<ServiceAlert>
    suspend fun removeAlert(alertId: String): OpResult<Unit>
    suspend fun suspendRoute(routeId: String, reason: String): OpResult<RouteStatus>
    suspend fun resumeRoute(routeId: String): OpResult<RouteStatus>

    companion object {
        const val DEFAULT_LIMIT = 100
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class LocalControlRoomRepository @Inject constructor(
    private val store: OperationsStore,
    private val auth: AuthRepository,
    private val auditLogger: AuditLogger,
    private val outbox: OutboxWriter,
    private val transitRepository: TransitRepository,
    private val appModeRepository: AppModeRepository,
    private val timeSource: TimeSource,
    private val ids: IdGenerator,
) : ControlRoomRepository {

    override fun observeAccess(): Flow<OpResult<Principal.Staff>> = auth.principal.map { principal ->
        when {
            principal !is Principal.Staff -> OpResult.Failed(OpError.NOT_SIGNED_IN)
            !RolePolicy.allows(principal.role, Permission.VIEW_CONTROL_ROOM) -> OpResult.Failed(OpError.FORBIDDEN)
            else -> OpResult.Ok(principal)
        }
    }

    private fun <T> guarded(permission: Permission, source: () -> Flow<T>): Flow<OpResult<T>> =
        auth.principal.flatMapLatest { principal ->
            if (principal is Principal.Staff && RolePolicy.allows(principal.role, permission)) {
                source().map { OpResult.Ok(it) }
            } else {
                flowOf(OpResult.Failed(if (principal is Principal.Staff) OpError.FORBIDDEN else OpError.NOT_SIGNED_IN))
            }
        }

    override fun observeAudit(limit: Int): Flow<OpResult<List<AuditEntry>>> =
        guarded(Permission.VIEW_AUDIT_LOG) { store.observeAudit(limit) }

    override fun observeDelayFeed(limit: Int): Flow<OpResult<List<DelayReport>>> = guarded(Permission.VIEW_CONTROL_ROOM) {
        appModeRepository.appMode.flatMapLatest { store.observeDelays(it.dataMode, limit) }
    }

    override fun observeActiveRuns(): Flow<OpResult<List<ServiceRun>>> = guarded(Permission.VIEW_CONTROL_ROOM) {
        appModeRepository.appMode.flatMapLatest { store.observeActiveRuns(it.dataMode) }
    }

    override suspend fun publishAlert(
        routeId: String?,
        title: String,
        message: String,
        severity: AlertSeverity,
    ): OpResult<ServiceAlert> {
        val staff = when (val auth = auth.authorize(Permission.PUBLISH_ALERT)) {
            is OpResult.Failed -> return auth
            is OpResult.Ok -> auth.value
        }
        val cleanTitle = title.trim()
        val cleanMessage = message.trim()
        if (cleanTitle.length !in MIN_TEXT..ServiceAlert.MAX_TITLE_LENGTH) return OpResult.Failed(OpError.INVALID_INPUT)
        if (cleanMessage.length !in MIN_TEXT..ServiceAlert.MAX_MESSAGE_LENGTH) return OpResult.Failed(OpError.INVALID_INPUT)
        if (routeId != null && transitRepository.getNetwork().routesById[routeId] == null) return OpResult.Failed(OpError.NOT_FOUND)

        val mode = appModeRepository.current().dataMode
        val alert = ServiceAlert(
            id = ids.newId(),
            mode = mode,
            routeId = routeId,
            title = cleanTitle,
            message = cleanMessage,
            severity = severity,
            createdBy = staff.accountId,
            createdAtMillis = timeSource.nowMillis(),
            removedAtMillis = null,
        )
        store.transaction {
            store.insertAlert(alert)
            auditLogger.log(staff.accountId, UserRole.CONTROL_ROOM, AuditAction.ALERT_PUBLISHED, "alert", alert.id, cleanTitle)
            if (mode == DataMode.LIVE) {
                val payload = AlertPayload(alert.id, routeId, cleanTitle, cleanMessage, severity.name, staff.accountId, alert.createdAtMillis)
                outbox.enqueue("alert:${alert.id}", OutboxType.ALERT_PUBLISHED, syncJson.encodeToString(payload))
            }
        }
        if (mode == DataMode.LIVE) outbox.requestSync()
        return OpResult.Ok(alert)
    }

    override suspend fun removeAlert(alertId: String): OpResult<Unit> {
        val staff = when (val auth = auth.authorize(Permission.REMOVE_ALERT)) {
            is OpResult.Failed -> return auth
            is OpResult.Ok -> auth.value
        }
        val now = timeSource.nowMillis()
        val result = store.transaction<OpResult<ServiceAlert>> {
            val alert = store.alert(alertId) ?: return@transaction OpResult.Failed(OpError.NOT_FOUND)
            // Removal is a tombstone: the alert stays in history, and removing twice is reported, not repeated.
            if (!store.removeAlert(alertId, now, staff.accountId)) return@transaction OpResult.Failed(OpError.ALREADY_DONE)
            auditLogger.log(staff.accountId, UserRole.CONTROL_ROOM, AuditAction.ALERT_REMOVED, "alert", alertId, alert.title)
            if (alert.mode == DataMode.LIVE) {
                val payload = AlertPayload(alert.id, alert.routeId, alert.title, alert.message, alert.severity.name, staff.accountId, now)
                outbox.enqueue("alert-removed:$alertId", OutboxType.ALERT_REMOVED, syncJson.encodeToString(payload))
            }
            OpResult.Ok(alert)
        }
        return when (result) {
            is OpResult.Failed -> result
            is OpResult.Ok -> {
                if (result.value.mode == DataMode.LIVE) outbox.requestSync()
                OpResult.Ok(Unit)
            }
        }
    }

    override suspend fun suspendRoute(routeId: String, reason: String): OpResult<RouteStatus> {
        val cleanReason = reason.trim()
        if (cleanReason.length !in MIN_TEXT..RouteStatus.MAX_REASON_LENGTH) {
            // Still authorise first so an unauthorised caller learns nothing about validation rules.
            return when (val auth = auth.authorize(Permission.SUSPEND_ROUTE)) {
                is OpResult.Failed -> auth
                is OpResult.Ok -> OpResult.Failed(OpError.INVALID_INPUT)
            }
        }
        return setRouteStatus(routeId, suspended = true, reason = cleanReason, permission = Permission.SUSPEND_ROUTE)
    }

    override suspend fun resumeRoute(routeId: String): OpResult<RouteStatus> =
        setRouteStatus(routeId, suspended = false, reason = "", permission = Permission.RESUME_ROUTE)

    private suspend fun setRouteStatus(
        routeId: String,
        suspended: Boolean,
        reason: String,
        permission: Permission,
    ): OpResult<RouteStatus> {
        val staff = when (val auth = auth.authorize(permission)) {
            is OpResult.Failed -> return auth
            is OpResult.Ok -> auth.value
        }
        val route = transitRepository.getNetwork().routesById[routeId] ?: return OpResult.Failed(OpError.NOT_FOUND)
        val mode = appModeRepository.current().dataMode
        val now = timeSource.nowMillis()

        val result = store.transaction<OpResult<RouteStatus>> {
            val current = store.routeStatus(routeId, mode)
            if ((current?.suspended ?: false) == suspended) return@transaction OpResult.Failed(OpError.ALREADY_DONE)
            // Last writer wins by timestamp: an update older than what is stored is refused, never applied.
            if (current != null && current.updatedAtMillis > now) return@transaction OpResult.Failed(OpError.STALE_UPDATE)

            val status = RouteStatus(routeId, mode, suspended, reason, now, staff.accountId)
            store.upsertRouteStatus(status)
            auditLogger.log(
                actorId = staff.accountId,
                actorRole = UserRole.CONTROL_ROOM,
                action = if (suspended) AuditAction.ROUTE_SUSPENDED else AuditAction.ROUTE_RESUMED,
                targetType = "route",
                targetId = routeId,
                details = listOf(route.number, reason).filter(String::isNotBlank).joinToString(": "),
            )
            if (mode == DataMode.LIVE) {
                val payload = RouteStatusPayload(routeId, suspended, reason, staff.accountId, now)
                outbox.enqueue("route:$routeId:$now", OutboxType.ROUTE_STATUS, syncJson.encodeToString(payload))
            }
            OpResult.Ok(status)
        }
        if (result is OpResult.Ok && mode == DataMode.LIVE) outbox.requestSync()
        return result
    }

    private companion object {
        const val MIN_TEXT = 3
    }
}
