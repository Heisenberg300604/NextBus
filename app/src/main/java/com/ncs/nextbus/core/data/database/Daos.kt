package com.ncs.nextbus.core.data.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface TransitDao {
    @Query("SELECT COUNT(*) FROM stops")
    suspend fun stopCount(): Int

    @Query("SELECT * FROM stops")
    suspend fun stops(): List<StopEntity>

    // LENGTH first so "st2" sorts before "st10".
    @Query("SELECT * FROM routes ORDER BY LENGTH(id), id")
    suspend fun routes(): List<RouteEntity>

    @Query("SELECT * FROM route_stops ORDER BY routeId, sequence")
    suspend fun routeStops(): List<RouteStopEntity>

    @Query("SELECT * FROM buses ORDER BY LENGTH(routeId), routeId, fleetIndex")
    suspend fun buses(): List<BusEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStops(stops: List<StopEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRoutes(routes: List<RouteEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRouteStops(routeStops: List<RouteStopEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBuses(buses: List<BusEntity>)

    @Query("DELETE FROM stops")
    suspend fun clearStops()

    @Query("DELETE FROM routes")
    suspend fun clearRoutes()

    @Query("DELETE FROM route_stops")
    suspend fun clearRouteStops()

    @Query("DELETE FROM buses")
    suspend fun clearBuses()
}

@Dao
interface UserDataDao {
    @Query("SELECT * FROM favorite_routes ORDER BY addedAtMillis DESC")
    fun favoriteRoutes(): Flow<List<FavoriteRouteEntity>>

    @Upsert
    suspend fun upsertFavoriteRoute(entity: FavoriteRouteEntity)

    @Query("DELETE FROM favorite_routes WHERE routeId = :routeId")
    suspend fun deleteFavoriteRoute(routeId: String)

    @Query("SELECT EXISTS(SELECT 1 FROM favorite_routes WHERE routeId = :routeId)")
    suspend fun isFavoriteRoute(routeId: String): Boolean

    @Query("SELECT * FROM saved_journeys ORDER BY savedAtMillis DESC")
    fun savedJourneys(): Flow<List<SavedJourneyEntity>>

    @Upsert
    suspend fun upsertSavedJourney(entity: SavedJourneyEntity)

    @Query("DELETE FROM saved_journeys WHERE fromStopId = :fromStopId AND toStopId = :toStopId")
    suspend fun deleteSavedJourney(fromStopId: String, toStopId: String)

    @Query("SELECT EXISTS(SELECT 1 FROM saved_journeys WHERE fromStopId = :fromStopId AND toStopId = :toStopId)")
    suspend fun isSavedJourney(fromStopId: String, toStopId: String): Boolean

    @Query("SELECT * FROM recent_searches ORDER BY searchedAtMillis DESC LIMIT :limit")
    fun recentSearches(limit: Int): Flow<List<RecentSearchEntity>>

    @Upsert
    suspend fun upsertRecentSearch(entity: RecentSearchEntity)

    @Query(
        "DELETE FROM recent_searches WHERE rowid NOT IN " +
            "(SELECT rowid FROM recent_searches ORDER BY searchedAtMillis DESC LIMIT :keep)",
    )
    suspend fun trimRecentSearches(keep: Int)

    @Query("DELETE FROM recent_searches")
    suspend fun clearRecentSearches()

    @Query("SELECT * FROM trips ORDER BY startedAtMillis DESC")
    fun trips(): Flow<List<TripEntity>>

    @Query("SELECT * FROM trips WHERE endedAtMillis IS NULL ORDER BY startedAtMillis DESC LIMIT 1")
    fun activeTrip(): Flow<TripEntity?>

    @Query("SELECT * FROM trips WHERE endedAtMillis IS NULL ORDER BY startedAtMillis DESC LIMIT 1")
    suspend fun currentActiveTrip(): TripEntity?

    @Insert
    suspend fun insertTrip(trip: TripEntity): Long

    @Query(
        "UPDATE trips SET endedAtMillis = :endedAtMillis, alightStopId = :alightStopId, " +
            "alightStopName = :alightStopName, distanceMeters = :distanceMeters WHERE id = :tripId",
    )
    suspend fun endTrip(
        tripId: Long,
        endedAtMillis: Long,
        alightStopId: String,
        alightStopName: String,
        distanceMeters: Double,
    )

    @Query("DELETE FROM trips WHERE id = :tripId")
    suspend fun deleteTrip(tripId: Long)

    @Query("DELETE FROM trips WHERE endedAtMillis IS NOT NULL")
    suspend fun clearCompletedTrips()
}

@Dao
interface StaffDao {
    @Query("SELECT COUNT(*) FROM staff_accounts")
    suspend fun count(): Int

    @Query("SELECT * FROM staff_accounts WHERE id = :id")
    suspend fun get(id: String): StaffAccountEntity?

    @Query("SELECT * FROM staff_accounts WHERE id = :id")
    fun observe(id: String): Flow<StaffAccountEntity?>

    @Query("SELECT * FROM staff_accounts WHERE shareContactInSos = 1 AND active = 1")
    fun observeConsenting(): Flow<List<StaffAccountEntity>>

    /** Existing rows win, so re-seeding never resets a driver's consent choice. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(accounts: List<StaffAccountEntity>)

    @Query("UPDATE staff_accounts SET shareContactInSos = :consent WHERE id = :id")
    suspend fun setConsent(id: String, consent: Boolean)

    @Query("SELECT busId FROM bus_assignments WHERE driverId = :driverId ORDER BY busId")
    suspend fun assignedBusIds(driverId: String): List<String>

    @Query("SELECT busId FROM bus_assignments WHERE driverId = :driverId ORDER BY busId")
    fun observeAssignedBusIds(driverId: String): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAssignments(assignments: List<BusAssignmentEntity>)

    @Query("DELETE FROM bus_assignments")
    suspend fun clearAssignments()
}

@Dao
interface OperationsDao {
    // ── Service runs ──
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertRun(run: ServiceRunEntity)

    @Query("SELECT * FROM service_runs WHERE id = :id")
    suspend fun run(id: String): ServiceRunEntity?

    @Query("SELECT * FROM service_runs WHERE driverId = :driverId AND mode = :mode AND endedAtMillis IS NULL LIMIT 1")
    suspend fun activeRunForDriver(driverId: String, mode: String): ServiceRunEntity?

    @Query("SELECT * FROM service_runs WHERE driverId = :driverId AND mode = :mode AND endedAtMillis IS NULL LIMIT 1")
    fun observeActiveRunForDriver(driverId: String, mode: String): Flow<ServiceRunEntity?>

    @Query("SELECT * FROM service_runs WHERE busId = :busId AND mode = :mode AND endedAtMillis IS NULL LIMIT 1")
    suspend fun activeRunForBus(busId: String, mode: String): ServiceRunEntity?

    @Query("SELECT * FROM service_runs WHERE mode = :mode AND endedAtMillis IS NULL ORDER BY startedAtMillis")
    fun observeActiveRuns(mode: String): Flow<List<ServiceRunEntity>>

    @Query("SELECT * FROM service_runs WHERE mode = :mode ORDER BY startedAtMillis DESC LIMIT :limit")
    fun observeRecentRuns(mode: String, limit: Int): Flow<List<ServiceRunEntity>>

    @Query("UPDATE service_runs SET endedAtMillis = :endedAtMillis WHERE id = :id AND endedAtMillis IS NULL")
    suspend fun endRun(id: String, endedAtMillis: Long): Int

    // ── GPS fixes ──
    @Insert
    suspend fun insertLocation(location: RunLocationEntity)

    @Query(
        "SELECT l.* FROM run_locations l JOIN service_runs r ON r.id = l.runId " +
            "WHERE r.mode = :mode AND r.endedAtMillis IS NULL AND l.id IN " +
            "(SELECT MAX(id) FROM run_locations GROUP BY runId)",
    )
    fun observeLatestLocationsOfActiveRuns(mode: String): Flow<List<RunLocationEntity>>

    @Query("SELECT * FROM run_locations WHERE runId = :runId ORDER BY id DESC LIMIT 1")
    fun observeLatestLocation(runId: String): Flow<RunLocationEntity?>

    // ── Delay reports ──
    /** Returns -1 when a report with the same id already exists (a retried submission). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertDelay(report: DelayReportEntity): Long

    @Query("SELECT * FROM delay_reports WHERE mode = :mode ORDER BY reportedAtMillis DESC LIMIT :limit")
    fun observeDelays(mode: String, limit: Int): Flow<List<DelayReportEntity>>

    @Query(
        "SELECT d.* FROM delay_reports d JOIN service_runs r ON r.id = d.runId " +
            "WHERE r.mode = :mode AND r.endedAtMillis IS NULL ORDER BY d.reportedAtMillis DESC",
    )
    fun observeDelaysOfActiveRuns(mode: String): Flow<List<DelayReportEntity>>

    @Query("SELECT * FROM delay_reports WHERE runId = :runId ORDER BY reportedAtMillis DESC")
    fun observeDelaysForRun(runId: String): Flow<List<DelayReportEntity>>

    // ── Alerts ──
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAlert(alert: ServiceAlertEntity)

    @Query("SELECT * FROM service_alerts WHERE id = :id")
    suspend fun alert(id: String): ServiceAlertEntity?

    @Query(
        "UPDATE service_alerts SET removedAtMillis = :removedAtMillis, removedBy = :removedBy " +
            "WHERE id = :id AND removedAtMillis IS NULL",
    )
    suspend fun removeAlert(id: String, removedAtMillis: Long, removedBy: String): Int

    @Query("SELECT * FROM service_alerts WHERE mode = :mode AND removedAtMillis IS NULL ORDER BY createdAtMillis DESC")
    fun observeActiveAlerts(mode: String): Flow<List<ServiceAlertEntity>>

    // ── Route status ──
    @Query("SELECT * FROM route_status WHERE routeId = :routeId AND mode = :mode")
    suspend fun routeStatus(routeId: String, mode: String): RouteStatusEntity?

    @Upsert
    suspend fun upsertRouteStatus(status: RouteStatusEntity)

    @Query("SELECT * FROM route_status WHERE mode = :mode")
    fun observeRouteStatuses(mode: String): Flow<List<RouteStatusEntity>>

    // ── Audit ──
    @Insert
    suspend fun insertAudit(entry: AuditEntity)

    @Query("SELECT * FROM audit_log ORDER BY timestampMillis DESC, id DESC LIMIT :limit")
    fun observeAudit(limit: Int): Flow<List<AuditEntity>>
}

@Dao
interface OutboxDao {
    /** Returns -1 when an item with the same idempotency key is already queued. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(item: OutboxEntity): Long

    @Query(
        "SELECT * FROM outbox WHERE state = 'PENDING' AND nextAttemptAtMillis <= :nowMillis " +
            "ORDER BY id LIMIT :limit",
    )
    suspend fun due(nowMillis: Long, limit: Int): List<OutboxEntity>

    @Query("DELETE FROM outbox WHERE id = :id")
    suspend fun delete(id: Long)

    @Query(
        "UPDATE outbox SET attempts = attempts + 1, nextAttemptAtMillis = :nextAttemptAtMillis, " +
            "lastError = :error WHERE id = :id",
    )
    suspend fun markRetry(id: Long, nextAttemptAtMillis: Long, error: String?)

    @Query("UPDATE outbox SET state = 'REJECTED', attempts = attempts + 1, lastError = :error WHERE id = :id")
    suspend fun markRejected(id: Long, error: String?)

    @Query("DELETE FROM outbox WHERE type = :type AND state = 'PENDING' AND createdAtMillis < :olderThanMillis")
    suspend fun prune(type: String, olderThanMillis: Long)

    @Query("SELECT COUNT(*) FROM outbox WHERE state = 'PENDING'")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM outbox WHERE state = 'REJECTED'")
    fun observeRejectedCount(): Flow<Int>
}
