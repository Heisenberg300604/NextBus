package com.ncs.nextbus.data

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ncs.nextbus.core.data.database.NextBusDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** v1 to v2 must keep user data, drop driver PII from buses, and add the operations tables. */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), NextBusDatabase::class.java)

    @Test
    fun migrate1To2_keepsUserDataAndRemovesDriverColumns() {
        helper.createDatabase(DB, 1).use { db ->
            db.execSQL("INSERT INTO stops (id, name, latitude, longitude) VALUES ('plaza', 'Sector 17 Plaza', 30.7, 76.7)")
            db.execSQL(
                "INSERT INTO buses (id, routeId, registration, capacity, driverName, driverPhone, fleetIndex, hasUnreliableGps) " +
                    "VALUES ('r1-b1', 'r1', 'CH01 GA 2101', 40, 'Someone', '+91 172 000 1100', 0, 0)",
            )
            db.execSQL("INSERT INTO favorite_routes (routeId, addedAtMillis) VALUES ('r1', 1)")
            db.execSQL("INSERT INTO saved_journeys (fromStopId, toStopId, savedAtMillis) VALUES ('a', 'b', 2)")
            db.execSQL(
                "INSERT INTO trips (busId, busRegistration, routeId, routeNumber, routeName, direction, boardStopId, " +
                    "boardStopName, startedAtMillis) VALUES ('r1-b1', 'CH01', 'r1', '1A', 'Campus', 'OUTBOUND', 'a', 'A', 3)",
            )
        }

        helper.runMigrationsAndValidate(DB, 2, true).use { db ->
            db.query("SELECT COUNT(*) FROM favorite_routes").use { it.moveToFirst(); assertEquals(1, it.getInt(0)) }
            db.query("SELECT COUNT(*) FROM saved_journeys").use { it.moveToFirst(); assertEquals(1, it.getInt(0)) }
            db.query("SELECT COUNT(*) FROM trips").use { it.moveToFirst(); assertEquals(1, it.getInt(0)) }
            db.query("SELECT nameHi, aliases FROM stops WHERE id = 'plaza'").use {
                it.moveToFirst()
                assertEquals("", it.getString(0))
                assertEquals("", it.getString(1))
            }
            val busColumns = mutableListOf<String>()
            db.query("PRAGMA table_info(buses)").use { c -> while (c.moveToNext()) busColumns += c.getString(c.getColumnIndexOrThrow("name")) }
            assertFalse("driverName" in busColumns)
            assertFalse("driverPhone" in busColumns)
            assertTrue("registration" in busColumns)
            listOf("staff_accounts", "service_runs", "delay_reports", "service_alerts", "route_status", "audit_log", "outbox").forEach { table ->
                db.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); assertEquals(0, it.getInt(0)) }
            }
        }
    }

    private companion object {
        const val DB = "migration-test.db"
    }
}
