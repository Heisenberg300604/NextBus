package com.ncs.nextbus.core.data.ops

import androidx.room.withTransaction
import com.ncs.nextbus.core.data.database.AuditEntity
import com.ncs.nextbus.core.data.database.NextBusDatabase
import com.ncs.nextbus.core.data.database.StaffAccountEntity
import com.ncs.nextbus.core.data.database.toDomain
import com.ncs.nextbus.core.data.database.toEntity
import com.ncs.nextbus.core.data.database.toFix
import com.ncs.nextbus.core.data.repository.StaffSeeder
import com.ncs.nextbus.core.model.AuditEntry
import com.ncs.nextbus.core.model.DataMode
import com.ncs.nextbus.core.model.DelayReport
import com.ncs.nextbus.core.model.LocationFix
import com.ncs.nextbus.core.model.RouteStatus
import com.ncs.nextbus.core.model.ServiceAlert
import com.ncs.nextbus.core.model.ServiceRun
import com.ncs.nextbus.core.model.StaffAccount
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** A staff account plus its credential hash. Never leaves the data layer. */
data class StaffCredentials(val account: StaffAccount, val pinHash: String, val pinSalt: String)

/**
 * Local system of record for operational data (staff, service runs, GPS, delays, alerts, route status
 * and audit). The business rules live in the repositories on top; this layer only stores and queries.
 */
interface OperationsStore {
    suspend fun <T> transaction(block: suspend () -> T): T

    // Staff
    suspend fun credentials(staffId: String): StaffCredentials?
    suspend fun staff(staffId: String): StaffAccount?
    fun observeStaff(staffId: String): Flow<StaffAccount?>
    fun observeConsentingStaff(): Flow<List<StaffAccount>>
    suspend fun setConsent(staffId: String, consent: Boolean)
    suspend fun assignedBusIds(driverId: String): List<String>
    fun observeAssignedBusIds(driverId: String): Flow<List<String>>

    // Service runs
    suspend fun run(runId: String): ServiceRun?
    suspend fun activeRunForDriver(driverId: String, mode: DataMode): ServiceRun?
    suspend fun activeRunForBus(busId: String, mode: DataMode): ServiceRun?
    fun observeActiveRunForDriver(driverId: String, mode: DataMode): Flow<ServiceRun?>
    fun observeActiveRuns(mode: DataMode): Flow<List<ServiceRun>>
    suspend fun insertRun(run: ServiceRun)

    /** Returns false if the run was already ended. */
    suspend fun endRun(runId: String, endedAtMillis: Long): Boolean

    // GPS
    suspend fun insertFix(runId: String, fix: LocationFix)
    fun observeLatestFixes(mode: DataMode): Flow<Map<String, LocationFix>>
    fun observeLatestFix(runId: String): Flow<LocationFix?>

    // Delays
    /** Returns false when a report with this id already exists. */
    suspend fun insertDelay(report: DelayReport): Boolean
    fun observeDelays(mode: DataMode, limit: Int): Flow<List<DelayReport>>
    fun observeDelaysOfActiveRuns(mode: DataMode): Flow<List<DelayReport>>
    fun observeDelaysForRun(runId: String): Flow<List<DelayReport>>

    // Alerts
    suspend fun insertAlert(alert: ServiceAlert)
    suspend fun alert(alertId: String): ServiceAlert?

    /** Returns false if the alert was already removed. */
    suspend fun removeAlert(alertId: String, removedAtMillis: Long, removedBy: String): Boolean
    fun observeActiveAlerts(mode: DataMode): Flow<List<ServiceAlert>>

    // Route status
    suspend fun routeStatus(routeId: String, mode: DataMode): RouteStatus?
    suspend fun upsertRouteStatus(status: RouteStatus)
    fun observeRouteStatuses(mode: DataMode): Flow<List<RouteStatus>>

    // Audit
    suspend fun insertAudit(entry: AuditEntry)
    fun observeAudit(limit: Int): Flow<List<AuditEntry>>
}

@Singleton
class RoomOperationsStore @Inject constructor(
    private val database: NextBusDatabase,
    private val staffSeeder: StaffSeeder,
) : OperationsStore {
    private val staffDao get() = database.staffDao()
    private val dao get() = database.operationsDao()

    override suspend fun <T> transaction(block: suspend () -> T): T = database.withTransaction { block() }

    override suspend fun credentials(staffId: String): StaffCredentials? {
        staffSeeder.ensureSeeded()
        val entity = staffDao.get(staffId) ?: return null
        val account = entity.toDomain() ?: return null
        return StaffCredentials(account, entity.pinHash, entity.pinSalt)
    }

    override suspend fun staff(staffId: String): StaffAccount? {
        staffSeeder.ensureSeeded()
        return staffDao.get(staffId)?.toDomain()
    }

    override fun observeStaff(staffId: String): Flow<StaffAccount?> =
        staffDao.observe(staffId).map { it?.toDomain() }.distinctUntilChanged()

    override fun observeConsentingStaff(): Flow<List<StaffAccount>> =
        staffDao.observeConsenting().map { list -> list.mapNotNull(StaffAccountEntity::toDomain) }

    override suspend fun setConsent(staffId: String, consent: Boolean) = staffDao.setConsent(staffId, consent)

    override suspend fun assignedBusIds(driverId: String): List<String> = staffDao.assignedBusIds(driverId)

    override fun observeAssignedBusIds(driverId: String): Flow<List<String>> = staffDao.observeAssignedBusIds(driverId)

    override suspend fun run(runId: String): ServiceRun? = dao.run(runId)?.toDomain()

    override suspend fun activeRunForDriver(driverId: String, mode: DataMode): ServiceRun? =
        dao.activeRunForDriver(driverId, mode.name)?.toDomain()

    override suspend fun activeRunForBus(busId: String, mode: DataMode): ServiceRun? =
        dao.activeRunForBus(busId, mode.name)?.toDomain()

    override fun observeActiveRunForDriver(driverId: String, mode: DataMode): Flow<ServiceRun?> =
        dao.observeActiveRunForDriver(driverId, mode.name).map { it?.toDomain() }.distinctUntilChanged()

    override fun observeActiveRuns(mode: DataMode): Flow<List<ServiceRun>> =
        dao.observeActiveRuns(mode.name).map { list -> list.mapNotNull { it.toDomain() } }

    override suspend fun insertRun(run: ServiceRun) = dao.insertRun(run.toEntity())

    override suspend fun endRun(runId: String, endedAtMillis: Long): Boolean = dao.endRun(runId, endedAtMillis) > 0

    override suspend fun insertFix(runId: String, fix: LocationFix) = dao.insertLocation(fix.toEntity(runId))

    override fun observeLatestFixes(mode: DataMode): Flow<Map<String, LocationFix>> =
        dao.observeLatestLocationsOfActiveRuns(mode.name).map { list -> list.associate { it.runId to it.toFix() } }

    override fun observeLatestFix(runId: String): Flow<LocationFix?> =
        dao.observeLatestLocation(runId).map { it?.toFix() }

    override suspend fun insertDelay(report: DelayReport): Boolean = dao.insertDelay(report.toEntity()) != -1L

    override fun observeDelays(mode: DataMode, limit: Int): Flow<List<DelayReport>> =
        dao.observeDelays(mode.name, limit).map { list -> list.mapNotNull { it.toDomain() } }

    override fun observeDelaysOfActiveRuns(mode: DataMode): Flow<List<DelayReport>> =
        dao.observeDelaysOfActiveRuns(mode.name).map { list -> list.mapNotNull { it.toDomain() } }

    override fun observeDelaysForRun(runId: String): Flow<List<DelayReport>> =
        dao.observeDelaysForRun(runId).map { list -> list.mapNotNull { it.toDomain() } }

    override suspend fun insertAlert(alert: ServiceAlert) = dao.insertAlert(alert.toEntity())

    override suspend fun alert(alertId: String): ServiceAlert? = dao.alert(alertId)?.toDomain()

    override suspend fun removeAlert(alertId: String, removedAtMillis: Long, removedBy: String): Boolean =
        dao.removeAlert(alertId, removedAtMillis, removedBy) > 0

    override fun observeActiveAlerts(mode: DataMode): Flow<List<ServiceAlert>> =
        dao.observeActiveAlerts(mode.name).map { list -> list.mapNotNull { it.toDomain() } }

    override suspend fun routeStatus(routeId: String, mode: DataMode): RouteStatus? =
        dao.routeStatus(routeId, mode.name)?.toDomain()

    override suspend fun upsertRouteStatus(status: RouteStatus) = dao.upsertRouteStatus(status.toEntity())

    override fun observeRouteStatuses(mode: DataMode): Flow<List<RouteStatus>> =
        dao.observeRouteStatuses(mode.name).map { list -> list.mapNotNull { it.toDomain() } }

    override suspend fun insertAudit(entry: AuditEntry) = dao.insertAudit(entry.toEntity())

    override fun observeAudit(limit: Int): Flow<List<AuditEntry>> =
        dao.observeAudit(limit).map { list -> list.mapNotNull(AuditEntity::toDomain) }
}
