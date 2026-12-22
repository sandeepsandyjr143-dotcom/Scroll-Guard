package com.scrollguard.data

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Validates MIGRATION_4_5 against the committed v4 and v5 schema JSON (MigrationTestHelper
 * fails if the migrated schema differs from what Room expects for v5) and proves that real
 * user data in every pre-existing table survives.
 */
@RunWith(RobolectricTestRunner::class)
class RoomMigrationTest {

    private val dbName = "migration-test"

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        ScrollGuardDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory()

    )

    /** Schemas are packaged into the debug variant's assets only (they never ship); in
     *  testReleaseUnitTest these migration checks are skipped, and they run in testDebugUnitTest. */
    @org.junit.Before fun schemasAvailable() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        org.junit.Assume.assumeTrue("Room schemas are debug-only assets",
            runCatching { assets.list("com.scrollguard.data.ScrollGuardDatabase")?.isNotEmpty() == true }.getOrDefault(false))
    }

    @Test
    fun migrate4To5_preservesAllExistingData_andAddsNewTables() {
        helper.createDatabase(dbName, 4).apply {
            execSQL("INSERT INTO monitored_apps (packageName, appName, addedTimestamp, groupId) VALUES ('com.yt', 'YouTube', 1, 'g1')")
            execSQL("INSERT INTO usage_records (date, secondsSaved, cyclesCompleted) VALUES (1700000000000, 3600, 3)")
            execSQL("INSERT INTO app_groups (id, name, freeDurationSec, lockDurationSec, allowDurationSec, colorHex) VALUES ('g1','Social',1800,600,120,'#FF6D00')")
            execSQL("INSERT INTO block_events (packageName, appName, timestamp, dateEpochDay, blockMode) VALUES ('com.yt','YouTube',5,20000,'FOCUS_TIMER')")
            execSQL("INSERT INTO parental_config (id, isPaired, familyId, role, globalEnabled, configVersion, lastSyncedAt) VALUES (1, 1, 'fam', 'child', 1, 9, 123)")
            execSQL("INSERT INTO parental_app_restrictions (packageName, appName, enabled, allowanceSeconds, consumedSeconds, consumedEpochDay) VALUES ('com.yt','YouTube',1,1800,700,20000)")
            close()
        }

        val db = helper.runMigrationsAndValidate(dbName, 5, true, ScrollGuardDatabase.MIGRATION_4_5)

        db.query("SELECT appName, groupId FROM monitored_apps").use { c ->
            assertTrue(c.moveToFirst()); assertEquals("YouTube", c.getString(0)); assertEquals("g1", c.getString(1))
        }
        db.query("SELECT secondsSaved, cyclesCompleted FROM usage_records").use { c ->
            assertTrue(c.moveToFirst()); assertEquals(3600L, c.getLong(0)); assertEquals(3, c.getInt(1))
        }
        db.query("SELECT COUNT(*) FROM block_events").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
        db.query("SELECT COUNT(*) FROM app_groups").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
        db.query("SELECT familyId, configVersion FROM parental_config").use { c ->
            assertTrue(c.moveToFirst()); assertEquals("fam", c.getString(0)); assertEquals(9L, c.getLong(1))
        }
        db.query("SELECT allowanceSeconds, consumedSeconds, bonusSeconds, bonusEpochDay, dailyLimitEnabled FROM parental_app_restrictions").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1800, c.getInt(0)); assertEquals(700L, c.getLong(1))
            assertEquals(0, c.getInt(2)); assertEquals(0L, c.getLong(3)); assertEquals(1, c.getInt(4))
        }
        db.execSQL("INSERT INTO app_rules (packageName, source, ruleType, appName, usageAllowanceMs, cooldownMs, updatedAtWallMs) VALUES ('com.yt','PERSONAL','USAGE_CYCLE','YouTube',600000,120000,1)")
        db.execSQL("INSERT INTO app_usage_state (packageName, source, cycleUsedMs, cycleIndex, dailyUsedMs, dailyEpochDay, updatedAtWallMs) VALUES ('com.yt','PERSONAL',240000,0,0,0,1)")
        db.query("SELECT cycleUsedMs FROM app_usage_state").use { c -> c.moveToFirst(); assertEquals(240000L, c.getLong(0)) }
        db.close()
    }

    @Test
    fun fullMigrationChain2To5_isValid() {
        helper.createDatabase(dbName, 2).close()
        helper.runMigrationsAndValidate(dbName, 5, true,
            ScrollGuardDatabase.MIGRATION_2_3, ScrollGuardDatabase.MIGRATION_3_4, ScrollGuardDatabase.MIGRATION_4_5).close()
    }
}
