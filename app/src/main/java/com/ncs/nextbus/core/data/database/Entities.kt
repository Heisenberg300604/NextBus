package com.ncs.nextbus.core.data.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// ── Transit network (seeded, replaced wholesale when the seed version changes) ──

@Entity(tableName = "stops")
data class StopEntity(
    @PrimaryKey val id: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    @ColumnInfo(defaultValue = "") val nameHi: String = "",
    /** Alternative names separated by `|`. */
    @ColumnInfo(defaultValue = "") val aliases: String = "",
)

@Entity(tableName = "routes")
data class RouteEntity(
    @PrimaryKey val id: String,
    val number: String,
    val name: String,
    val colorArgb: Long,
    val fuelType: String,
    val headwayMinutes: Int,
    val layoverMinutes: Double,
    /** Route geometry as `lat,lng;lat,lng;...`. */
    val path: String,
)

@Entity(
    tableName = "route_stops",
    primaryKeys = ["routeId", "sequence"],
    indices = [Index("stopId")],
)
data class RouteStopEntity(
    val routeId: String,
    val sequence: Int,
    val stopId: String,
    val distanceFromStartMeters: Double,
    val minutesFromStart: Double,
)

@Entity(tableName = "buses", indices = [Index("routeId")])
data class BusEntity(
    @PrimaryKey val id: String,
    val routeId: String,
    val registration: String,
    val capacity: Int,
    val fleetIndex: Int,
    val hasUnreliableGps: Boolean,
)

// ── User data (never touched by re-seeding) ──

@Entity(tableName = "favorite_routes")
data class FavoriteRouteEntity(
    @PrimaryKey val routeId: String,
    val addedAtMillis: Long,
)

@Entity(tableName = "saved_journeys", primaryKeys = ["fromStopId", "toStopId"])
data class SavedJourneyEntity(
    val fromStopId: String,
    val toStopId: String,
    val savedAtMillis: Long,
)

@Entity(tableName = "recent_searches", primaryKeys = ["fromStopId", "toStopId"])
data class RecentSearchEntity(
    val fromStopId: String,
    val toStopId: String,
    val searchedAtMillis: Long,
)

@Entity(tableName = "trips")
data class TripEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val busId: String,
    val busRegistration: String,
    val routeId: String,
    val routeNumber: String,
    val routeName: String,
    val direction: String,
    val boardStopId: String,
    val boardStopName: String,
    val alightStopId: String?,
    val alightStopName: String?,
    val startedAtMillis: Long,
    val endedAtMillis: Long?,
    val distanceMeters: Double?,
)

// ── Operations (schema v2). Every operational row carries the data mode it was created in. ──

/** Provisioned staff. Seeded once; never created from the app. */
@Entity(tableName = "staff_accounts")
data class StaffAccountEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val role: String,
    val phone: String,
    /** PBKDF2 hash of the PIN, hex encoded. The PIN itself is never stored. */
    val pinHash: String,
    val pinSalt: String,
    val active: Boolean,
    val shareContactInSos: Boolean,
)

/** Which buses a driver may operate. Replaced together with the transit network on re-seed. */
@Entity(tableName = "bus_assignments", primaryKeys = ["driverId", "busId"], indices = [Index("busId")])
data class BusAssignmentEntity(
    val driverId: String,
    val busId: String,
)

@Entity(
    tableName = "service_runs",
    indices = [Index("driverId", "mode", "endedAtMillis"), Index("busId", "mode", "endedAtMillis")],
)
data class ServiceRunEntity(
    @PrimaryKey val id: String,
    val mode: String,
    val busId: String,
    val routeId: String,
    val direction: String,
    val driverId: String,
    val startedAtMillis: Long,
    val endedAtMillis: Long?,
)

@Entity(tableName = "run_locations", indices = [Index("runId", "recordedAtMillis")])
data class RunLocationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val runId: String,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float?,
    val speedMetersPerSecond: Float?,
    val bearingDegrees: Float?,
    val recordedAtMillis: Long,
)

@Entity(
    tableName = "delay_reports",
    indices = [Index("runId"), Index("mode", "reportedAtMillis")],
)
data class DelayReportEntity(
    /** Client-generated id; doubles as the idempotency key, so a retried submission is stored once. */
    @PrimaryKey val id: String,
    val mode: String,
    val runId: String,
    val busId: String,
    val routeId: String,
    val driverId: String,
    val minutes: Int,
    val reason: String,
    val note: String,
    val reportedAtMillis: Long,
)

@Entity(tableName = "service_alerts", indices = [Index("mode", "removedAtMillis")])
data class ServiceAlertEntity(
    @PrimaryKey val id: String,
    val mode: String,
    val routeId: String?,
    val title: String,
    val message: String,
    val severity: String,
    val createdBy: String,
    val createdAtMillis: Long,
    val removedAtMillis: Long?,
    val removedBy: String?,
)

@Entity(tableName = "route_status", primaryKeys = ["routeId", "mode"])
data class RouteStatusEntity(
    val routeId: String,
    val mode: String,
    val suspended: Boolean,
    val reason: String,
    val updatedAtMillis: Long,
    val updatedBy: String,
)

@Entity(tableName = "audit_log", indices = [Index("timestampMillis")])
data class AuditEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val mode: String,
    val actorId: String,
    val actorRole: String,
    val action: String,
    val targetType: String,
    val targetId: String,
    val details: String,
    val timestampMillis: Long,
)

/** Operations waiting to be uploaded. Rows are deleted only after the server accepts them. */
@Entity(
    tableName = "outbox",
    indices = [Index(value = ["idempotencyKey"], unique = true), Index("state", "nextAttemptAtMillis")],
)
data class OutboxEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val idempotencyKey: String,
    val type: String,
    val payload: String,
    val createdAtMillis: Long,
    val attempts: Int = 0,
    val nextAttemptAtMillis: Long,
    val lastError: String? = null,
    val state: String,
)
