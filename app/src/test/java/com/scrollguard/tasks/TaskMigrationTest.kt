package com.scrollguard.tasks

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.scrollguard.data.ScrollGuardDatabase
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TaskMigrationTest {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(),
        ScrollGuardDatabase::class.java, emptyList(), FrameworkSQLiteOpenHelperFactory())

    /** Schemas are packaged into the debug variant's assets only (they never ship); in
     *  testReleaseUnitTest these migration checks are skipped, and they run in testDebugUnitTest. */
    @org.junit.Before fun schemasAvailable() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        org.junit.Assume.assumeTrue("Room schemas are debug-only assets",
            runCatching { assets.list("com.scrollguard.data.ScrollGuardDatabase")?.isNotEmpty() == true }.getOrDefault(false))
    }

    @Test fun migration5To6PreservesExistingDataAndCreatesTasks() {
        helper.createDatabase("tasks-migration", 5).apply {
            execSQL("INSERT INTO app_groups (id, name, freeDurationSec, lockDurationSec, allowDurationSec, colorHex) VALUES ('g','Focus',1800,600,120,'#000000')")
            close()
        }
        helper.runMigrationsAndValidate("tasks-migration", 6, true, ScrollGuardDatabase.MIGRATION_5_6).use { db ->
            db.query("SELECT name FROM app_groups WHERE id = 'g'").use { c -> c.moveToFirst(); assertEquals("Focus", c.getString(0)) }
            db.execSQL("INSERT INTO personal_tasks (title, createdAt, scheduledAt, originalScheduledAt, nextReminderAt, status, reminderMode, snoozeCount, scheduleRevision) VALUES ('Book tickets', 1, 2, 2, 2, 'SCHEDULED', 'GENTLE', 0, 1)")
            db.query("SELECT title FROM personal_tasks").use { c -> c.moveToFirst(); assertEquals("Book tickets", c.getString(0)) }
        }
    }

    @Test fun migrationChain2To6IsValid() {
        helper.createDatabase("tasks-chain", 2).close()
        helper.runMigrationsAndValidate("tasks-chain", 6, true,
            ScrollGuardDatabase.MIGRATION_2_3,
            ScrollGuardDatabase.MIGRATION_3_4,
            ScrollGuardDatabase.MIGRATION_4_5,
            ScrollGuardDatabase.MIGRATION_5_6).close()
    }
}
