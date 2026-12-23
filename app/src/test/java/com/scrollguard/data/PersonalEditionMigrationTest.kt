package com.scrollguard.data

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * MIGRATION_6_7 (Personal Edition): every personal row survives; only Family data goes, and
 * parent-managed limits are never converted into personal rules.
 */
@RunWith(RobolectricTestRunner::class)
class PersonalEditionMigrationTest {

    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(),
        ScrollGuardDatabase::class.java, emptyList(), FrameworkSQLiteOpenHelperFactory())

    @Before fun schemasAvailable() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        org.junit.Assume.assumeTrue("Room schemas are debug-only assets",
            runCatching { assets.list("com.scrollguard.data.ScrollGuardDatabase")?.isNotEmpty() == true }.getOrDefault(false))
    }

    private fun seedCombinedInstall(name: String) = helper.createDatabase(name, 6).apply {
        // Personal data
        execSQL("INSERT INTO app_rules (packageName, source, ruleType, appName, usageAllowanceMs, cooldownMs, updatedAtWallMs) VALUES ('com.insta','PERSONAL','USAGE_CYCLE','Instagram',600000,300000,1)")
        execSQL("INSERT INTO app_rules (packageName, source, ruleType, appName, dailyAllowanceMs, updatedAtWallMs) VALUES ('com.yt','PERSONAL','DAILY_ALLOWANCE','YouTube',3600000,1)")
        execSQL("INSERT INTO app_usage_state (packageName, source, cycleUsedMs, cycleIndex, cooldownStartElapsedMs, cooldownEndElapsedMs, cooldownEndWallMs, cooldownBootCount, dailyUsedMs, dailyEpochDay, updatedAtWallMs) VALUES ('com.insta','PERSONAL',600000,3,1000,301000,99000,7,0,0,1)")
        execSQL("INSERT INTO personal_tasks (title, createdAt, scheduledAt, originalScheduledAt, nextReminderAt, status, reminderMode, snoozeCount, scheduleRevision) VALUES ('Book tickets', 1, 2, 2, 2, 'SCHEDULED', 'ATTENTION', 0, 1)")
        execSQL("INSERT INTO app_groups (id, name, freeDurationSec, lockDurationSec, allowDurationSec, colorHex) VALUES ('g','Social',1800,600,120,'#FF6D00')")
        execSQL("INSERT INTO usage_records (date, secondsSaved, cyclesCompleted) VALUES (1700000000000, 3600, 3)")
        execSQL("INSERT INTO block_events (packageName, appName, timestamp, dateEpochDay, blockMode) VALUES ('com.insta','Instagram',5,20000,'APP_RULE')")
        // Family data from the combined build
        execSQL("INSERT INTO app_rules (packageName, source, ruleType, appName, updatedAtWallMs) VALUES ('com.insta','PARENT','IMMEDIATE_BLOCK','Instagram',1)")
        execSQL("INSERT INTO app_rules (packageName, source, ruleType, appName, usageAllowanceMs, cooldownMs, updatedAtWallMs) VALUES ('com.tiktok','PARENT','USAGE_CYCLE','TikTok',60000,600000,1)")
        execSQL("INSERT INTO app_usage_state (packageName, source, cycleUsedMs, cycleIndex, dailyUsedMs, dailyEpochDay, updatedAtWallMs) VALUES ('com.tiktok','PARENT',60000,0,0,0,1)")
        execSQL("INSERT INTO block_events (packageName, appName, timestamp, dateEpochDay, blockMode) VALUES ('com.tiktok','TikTok',6,20000,'PARENTAL_LIMIT')")
        execSQL("INSERT INTO parental_config (id, isPaired, familyId, role, globalEnabled, configVersion, lastSyncedAt) VALUES (1, 1, 'fam', 'child', 1, 9, 123)")
        execSQL("INSERT INTO parental_app_restrictions (packageName, appName, enabled, allowanceSeconds, consumedSeconds, consumedEpochDay, bonusSeconds, bonusEpochDay, dailyLimitEnabled) VALUES ('com.tiktok','TikTok',1,1800,700,20000,0,0,1)")
        close()
    }

    @Test fun migrate6To7_keepsEveryPersonalRow_andRemovesOnlyFamilyData() {
        seedCombinedInstall("personal-migration")
        val db = helper.runMigrationsAndValidate("personal-migration", 7, true, ScrollGuardDatabase.MIGRATION_6_7)

        db.query("SELECT packageName, source, ruleType, usageAllowanceMs, cooldownMs, dailyAllowanceMs FROM app_rules ORDER BY packageName").use { c ->
            assertEquals(2, c.count)
            c.moveToFirst()
            assertEquals("com.insta", c.getString(0)); assertEquals("PERSONAL", c.getString(1)); assertEquals("USAGE_CYCLE", c.getString(2))
            assertEquals(600000L, c.getLong(3)); assertEquals(300000L, c.getLong(4))
            c.moveToNext()
            assertEquals("com.yt", c.getString(0)); assertEquals("DAILY_ALLOWANCE", c.getString(2)); assertEquals(3600000L, c.getLong(5))
        }
        // The running personal cooldown is preserved exactly.
        db.query("SELECT packageName, cycleUsedMs, cycleIndex, cooldownEndElapsedMs, cooldownEndWallMs, cooldownBootCount FROM app_usage_state").use { c ->
            assertEquals(1, c.count); c.moveToFirst()
            assertEquals("com.insta", c.getString(0)); assertEquals(600000L, c.getLong(1)); assertEquals(3, c.getInt(2))
            assertEquals(301000L, c.getLong(3)); assertEquals(99000L, c.getLong(4)); assertEquals(7, c.getInt(5))
        }
        db.query("SELECT title, reminderMode FROM personal_tasks").use { c ->
            c.moveToFirst(); assertEquals("Book tickets", c.getString(0)); assertEquals("ATTENTION", c.getString(1))
        }
        db.query("SELECT COUNT(*) FROM app_groups").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
        db.query("SELECT COUNT(*) FROM usage_records").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
        db.query("SELECT blockMode FROM block_events").use { c ->
            assertEquals(1, c.count); c.moveToFirst(); assertEquals("APP_RULE", c.getString(0))
        }
        // Parent-managed TikTok limit was NOT turned into a personal rule.
        db.query("SELECT COUNT(*) FROM app_rules WHERE packageName = 'com.tiktok'").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
        db.query("SELECT name FROM sqlite_master WHERE type='table' AND name LIKE 'parental%'").use { c -> assertFalse(c.moveToFirst()) }
        // One More Minute columns exist and start at zero for the preserved cooldown.
        db.query("SELECT penaltyAddedMs, penaltyAttempts FROM app_usage_state").use { c ->
            assertTrue(c.moveToFirst()); assertEquals(0L, c.getLong(0)); assertEquals(0, c.getInt(1))
        }
        db.close()
    }

    @Test fun migrate6To7_isSafeOnAPersonalOnlyInstall() {
        helper.createDatabase("personal-only", 6).apply {
            execSQL("INSERT INTO app_rules (packageName, source, ruleType, appName, usageAllowanceMs, cooldownMs, updatedAtWallMs) VALUES ('com.insta','PERSONAL','USAGE_CYCLE','Instagram',600000,300000,1)")
            close()
        }
        helper.runMigrationsAndValidate("personal-only", 7, true, ScrollGuardDatabase.MIGRATION_6_7).use { db ->
            db.query("SELECT COUNT(*) FROM app_rules").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
        }
    }

    @Test fun fullChain2To7IsValid() {
        helper.createDatabase("chain-7", 2).close()
        helper.runMigrationsAndValidate("chain-7", 7, true,
            ScrollGuardDatabase.MIGRATION_2_3, ScrollGuardDatabase.MIGRATION_3_4, ScrollGuardDatabase.MIGRATION_4_5,
            ScrollGuardDatabase.MIGRATION_5_6, ScrollGuardDatabase.MIGRATION_6_7).close()
        assertTrue(true)
    }
}
