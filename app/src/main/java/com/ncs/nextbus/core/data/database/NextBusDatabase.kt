package com.ncs.nextbus.core.data.database

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.DeleteColumn
import androidx.room.RoomDatabase
import androidx.room.migration.AutoMigrationSpec

@Database(
    entities = [
        StopEntity::class,
        RouteEntity::class,
        RouteStopEntity::class,
        BusEntity::class,
        FavoriteRouteEntity::class,
        SavedJourneyEntity::class,
        RecentSearchEntity::class,
        TripEntity::class,
        StaffAccountEntity::class,
        BusAssignmentEntity::class,
        ServiceRunEntity::class,
        RunLocationEntity::class,
        DelayReportEntity::class,
        ServiceAlertEntity::class,
        RouteStatusEntity::class,
        AuditEntity::class,
        OutboxEntity::class,
    ],
    version = 2,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2, spec = NextBusDatabase.Migration1To2::class)],
)
abstract class NextBusDatabase : RoomDatabase() {
    abstract fun transitDao(): TransitDao
    abstract fun userDataDao(): UserDataDao
    abstract fun staffDao(): StaffDao
    abstract fun operationsDao(): OperationsDao
    abstract fun outboxDao(): OutboxDao

    /**
     * v1 to v2: adds the operations tables and Hindi stop names, and removes driver PII from `buses`.
     * User data (favourites, saved journeys, recent searches, trips) is kept. Transit tables are
     * re-seeded afterwards because the seed version changes too.
     */
    @DeleteColumn.Entries(
        DeleteColumn(tableName = "buses", columnName = "driverName"),
        DeleteColumn(tableName = "buses", columnName = "driverPhone"),
    )
    class Migration1To2 : AutoMigrationSpec

    companion object {
        const val NAME = "nextbus.db"
    }
}
