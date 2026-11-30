package com.ncs.nextbus.core.model

// ── Roles and access ─────────────────────────────────────────────────────────────────────────────

enum class UserRole { PASSENGER, DRIVER, CONTROL_ROOM }

/** Everything a signed-in principal may do. Checked in the data layer, never only in the UI. */
enum class Permission {
    VIEW_DRIVER_CONSOLE,
    START_SERVICE_RUN,
    END_SERVICE_RUN,
    REPORT_DELAY,
    RECORD_RUN_LOCATION,
    MANAGE_OWN_CONSENT,
    VIEW_CONTROL_ROOM,
    PUBLISH_ALERT,
    REMOVE_ALERT,
    SUSPEND_ROUTE,
    RESUME_ROUTE,
    VIEW_AUDIT_LOG,
}

object RolePolicy {
    private val driver = setOf(
        Permission.VIEW_DRIVER_CONSOLE,
        Permission.START_SERVICE_RUN,
        Permission.END_SERVICE_RUN,
        Permission.REPORT_DELAY,
        Permission.RECORD_RUN_LOCATION,
        Permission.MANAGE_OWN_CONSENT,
    )
    private val controlRoom = setOf(
        Permission.VIEW_CONTROL_ROOM,
        Permission.PUBLISH_ALERT,
        Permission.REMOVE_ALERT,
        Permission.SUSPEND_ROUTE,
        Permission.RESUME_ROUTE,
        Permission.VIEW_AUDIT_LOG,
    )

    fun permissionsOf(role: UserRole): Set<Permission> = when (role) {
        UserRole.PASSENGER -> emptySet()
        UserRole.DRIVER -> driver
        UserRole.CONTROL_ROOM -> controlRoom
    }

    fun allows(role: UserRole, permission: Permission): Boolean = permission in permissionsOf(role)
}

/** Who is using the app right now. Passengers are anonymous. */
sealed interface Principal {
    val role: UserRole

    data object Passenger : Principal {
        override val role: UserRole = UserRole.PASSENGER
    }

    data class Staff(
        val accountId: String,
        val displayName: String,
        override val role: UserRole,
        val expiresAtMillis: Long,
    ) : Principal
}

/**
 * A provisioned staff account (driver or control room). Accounts are created by an administrative
 * process (the seeded roster), never by the app itself.
 */
data class StaffAccount(
    val id: String,
    val displayName: String,
    val role: UserRole,
    val phone: String,
    val active: Boolean,
    /** Driver's opt-in to having their name and number included in passengers' SOS messages. */
    val shareContactInSos: Boolean,
)

// ── Data modes ───────────────────────────────────────────────────────────────────────────────────

/**
 * [DEMO] shows the simulated fleet; [LIVE] shows only buses whose driver is running a service run
 * with GPS on this device. Every operational record is stamped with the mode it was created in, and
 * the two never mix.
 */
enum class DataMode { DEMO, LIVE }

enum class SimulationSpeed(val factor: Int) { REAL_TIME(1), FAST(30) }

data class AppMode(
    val dataMode: DataMode = DataMode.DEMO,
    val simulationSpeed: SimulationSpeed = SimulationSpeed.REAL_TIME,
)

// ── Driver operations ────────────────────────────────────────────────────────────────────────────

enum class ServiceRunStatus { ACTIVE, ENDED }

/**
 * A driver operating a bus on a route. Distinct from a passenger's [Trip]: a service run is
 * operational data owned by the driver, a trip is a passenger's personal history.
 */
data class ServiceRun(
    val id: String,
    val mode: DataMode,
    val busId: String,
    val routeId: String,
    val direction: Direction,
    val driverId: String,
    val startedAtMillis: Long,
    val endedAtMillis: Long?,
) {
    val status: ServiceRunStatus get() = if (endedAtMillis == null) ServiceRunStatus.ACTIVE else ServiceRunStatus.ENDED
    val isActive: Boolean get() = endedAtMillis == null
}

/** One GPS fix recorded during a service run. */
data class LocationFix(
    val point: GeoPoint,
    val accuracyMeters: Float?,
    val speedMetersPerSecond: Float?,
    val bearingDegrees: Float?,
    val recordedAtMillis: Long,
)

enum class DelayReason { TRAFFIC, BREAKDOWN, DIVERSION, OTHER }

object DelayOptions {
    /** The only delay values a driver can report. */
    val MINUTES: List<Int> = listOf(5, 10, 15, 30)
    const val MAX_NOTE_LENGTH = 140
}

data class DelayReport(
    val id: String,
    val mode: DataMode,
    val runId: String,
    val busId: String,
    val routeId: String,
    val driverId: String,
    val minutes: Int,
    val reason: DelayReason,
    val note: String,
    val reportedAtMillis: Long,
)

// ── Control room ─────────────────────────────────────────────────────────────────────────────────

enum class AlertSeverity { INFO, WARNING, SEVERE }

/** A service alert. [routeId] null means it applies to the whole network. */
data class ServiceAlert(
    val id: String,
    val mode: DataMode,
    val routeId: String?,
    val title: String,
    val message: String,
    val severity: AlertSeverity,
    val createdBy: String,
    val createdAtMillis: Long,
    val removedAtMillis: Long?,
) {
    val isActive: Boolean get() = removedAtMillis == null

    companion object {
        const val MAX_TITLE_LENGTH = 60
        const val MAX_MESSAGE_LENGTH = 280
    }
}

data class RouteStatus(
    val routeId: String,
    val mode: DataMode,
    val suspended: Boolean,
    val reason: String,
    val updatedAtMillis: Long,
    val updatedBy: String,
) {
    companion object {
        const val MAX_REASON_LENGTH = 140
    }
}

enum class AuditAction {
    SIGN_IN,
    SIGN_IN_FAILED,
    SIGN_OUT,
    RUN_STARTED,
    RUN_ENDED,
    DELAY_REPORTED,
    CONSENT_CHANGED,
    ALERT_PUBLISHED,
    ALERT_REMOVED,
    ROUTE_SUSPENDED,
    ROUTE_RESUMED,
}

data class AuditEntry(
    val id: Long,
    val mode: DataMode,
    val actorId: String,
    val actorRole: UserRole,
    val action: AuditAction,
    val targetType: String,
    val targetId: String,
    val details: String,
    val timestampMillis: Long,
)

/** Upload state of the offline outbox. */
data class SyncStatus(
    val pending: Int = 0,
    val rejected: Int = 0,
    val backendConfigured: Boolean = false,
)

// ── Results ──────────────────────────────────────────────────────────────────────────────────────

enum class OpError {
    NOT_SIGNED_IN,
    SESSION_EXPIRED,
    FORBIDDEN,
    ACCOUNT_DISABLED,
    BUS_NOT_ASSIGNED,
    BUS_ALREADY_IN_SERVICE,
    DRIVER_ALREADY_ON_RUN,
    NO_ACTIVE_RUN,
    RUN_NOT_OWNED,
    ROUTE_SUSPENDED,
    INVALID_DELAY,
    INVALID_INPUT,
    NOT_FOUND,
    ALREADY_DONE,
    STALE_UPDATE,
}

sealed interface OpResult<out T> {
    data class Ok<T>(val value: T) : OpResult<T>
    data class Failed(val error: OpError) : OpResult<Nothing>
}

inline fun <T, R> OpResult<T>.then(block: (T) -> OpResult<R>): OpResult<R> = when (this) {
    is OpResult.Ok -> block(value)
    is OpResult.Failed -> this
}
