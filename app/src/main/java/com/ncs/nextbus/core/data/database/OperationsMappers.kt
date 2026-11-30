package com.ncs.nextbus.core.data.database

import com.ncs.nextbus.core.model.AlertSeverity
import com.ncs.nextbus.core.model.AuditAction
import com.ncs.nextbus.core.model.AuditEntry
import com.ncs.nextbus.core.model.DataMode
import com.ncs.nextbus.core.model.DelayReason
import com.ncs.nextbus.core.model.DelayReport
import com.ncs.nextbus.core.model.Direction
import com.ncs.nextbus.core.model.GeoPoint
import com.ncs.nextbus.core.model.LocationFix
import com.ncs.nextbus.core.model.RouteStatus
import com.ncs.nextbus.core.model.ServiceAlert
import com.ncs.nextbus.core.model.ServiceRun
import com.ncs.nextbus.core.model.StaffAccount
import com.ncs.nextbus.core.model.UserRole

/** Unknown enum names (e.g. written by a newer app version) map to null so the row is skipped, not crashed on. */
internal inline fun <reified E : Enum<E>> enumOrNull(name: String): E? =
    runCatching { enumValueOf<E>(name) }.getOrNull()

internal fun StaffAccountEntity.toDomain(): StaffAccount? {
    val role = enumOrNull<UserRole>(role) ?: return null
    return StaffAccount(id, displayName, role, phone, active, shareContactInSos)
}

internal fun ServiceRunEntity.toDomain(): ServiceRun? {
    val mode = enumOrNull<DataMode>(mode) ?: return null
    val direction = enumOrNull<Direction>(direction) ?: return null
    return ServiceRun(id, mode, busId, routeId, direction, driverId, startedAtMillis, endedAtMillis)
}

internal fun ServiceRun.toEntity() = ServiceRunEntity(
    id = id,
    mode = mode.name,
    busId = busId,
    routeId = routeId,
    direction = direction.name,
    driverId = driverId,
    startedAtMillis = startedAtMillis,
    endedAtMillis = endedAtMillis,
)

internal fun RunLocationEntity.toFix() = LocationFix(
    point = GeoPoint(latitude, longitude),
    accuracyMeters = accuracyMeters,
    speedMetersPerSecond = speedMetersPerSecond,
    bearingDegrees = bearingDegrees,
    recordedAtMillis = recordedAtMillis,
)

internal fun LocationFix.toEntity(runId: String) = RunLocationEntity(
    runId = runId,
    latitude = point.latitude,
    longitude = point.longitude,
    accuracyMeters = accuracyMeters,
    speedMetersPerSecond = speedMetersPerSecond,
    bearingDegrees = bearingDegrees,
    recordedAtMillis = recordedAtMillis,
)

internal fun DelayReportEntity.toDomain(): DelayReport? {
    val mode = enumOrNull<DataMode>(mode) ?: return null
    val reason = enumOrNull<DelayReason>(reason) ?: DelayReason.OTHER
    return DelayReport(id, mode, runId, busId, routeId, driverId, minutes, reason, note, reportedAtMillis)
}

internal fun DelayReport.toEntity() = DelayReportEntity(
    id = id,
    mode = mode.name,
    runId = runId,
    busId = busId,
    routeId = routeId,
    driverId = driverId,
    minutes = minutes,
    reason = reason.name,
    note = note,
    reportedAtMillis = reportedAtMillis,
)

internal fun ServiceAlertEntity.toDomain(): ServiceAlert? {
    val mode = enumOrNull<DataMode>(mode) ?: return null
    val severity = enumOrNull<AlertSeverity>(severity) ?: AlertSeverity.INFO
    return ServiceAlert(id, mode, routeId, title, message, severity, createdBy, createdAtMillis, removedAtMillis)
}

internal fun ServiceAlert.toEntity(removedBy: String? = null) = ServiceAlertEntity(
    id = id,
    mode = mode.name,
    routeId = routeId,
    title = title,
    message = message,
    severity = severity.name,
    createdBy = createdBy,
    createdAtMillis = createdAtMillis,
    removedAtMillis = removedAtMillis,
    removedBy = removedBy,
)

internal fun RouteStatusEntity.toDomain(): RouteStatus? {
    val mode = enumOrNull<DataMode>(mode) ?: return null
    return RouteStatus(routeId, mode, suspended, reason, updatedAtMillis, updatedBy)
}

internal fun RouteStatus.toEntity() = RouteStatusEntity(
    routeId = routeId,
    mode = mode.name,
    suspended = suspended,
    reason = reason,
    updatedAtMillis = updatedAtMillis,
    updatedBy = updatedBy,
)

internal fun AuditEntity.toDomain(): AuditEntry? {
    val mode = enumOrNull<DataMode>(mode) ?: return null
    val role = enumOrNull<UserRole>(actorRole) ?: return null
    val action = enumOrNull<AuditAction>(action) ?: return null
    return AuditEntry(id, mode, actorId, role, action, targetType, targetId, details, timestampMillis)
}

internal fun AuditEntry.toEntity() = AuditEntity(
    id = id,
    mode = mode.name,
    actorId = actorId,
    actorRole = actorRole.name,
    action = action.name,
    targetType = targetType,
    targetId = targetId,
    details = details,
    timestampMillis = timestampMillis,
)
