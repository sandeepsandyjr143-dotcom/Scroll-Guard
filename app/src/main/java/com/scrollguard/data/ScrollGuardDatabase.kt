package com.scrollguard.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.scrollguard.data.rules.AppRuleEntity
import com.scrollguard.data.rules.AppUsageStateEntity
import com.scrollguard.data.rules.RuleDao
import com.scrollguard.tasks.TaskDao
import com.scrollguard.tasks.TaskEntity

/**
 * Migration strategy: schema export was OFF prior to this version, so there is no committed
 * schema JSON to safely author a real 1->2 migration against — guessing the historical column
 * layout and writing a migration blind risks a runtime crash for anyone still on v1, which
 * would be worse than a clean rebuild. Usage-history rows are low-stakes (a local activity log,
 * not the user's configuration or account data), so a destructive fallback for this specific,
 * already-shipped jump is a deliberate, disclosed trade-off — not an oversight.
 *
 * Schema export is now ON and schemas are committed under app/schemas/, so every migration
 * from version 3 onward can and must be a real, tested androidx.room.migration.Migration
 * rather than relying on fallbackToDestructiveMigration() again.
 */
@Database(
    entities = [
        AppEntry::class,
        UsageRecord::class,
        AppGroup::class,
        BlockEvent::class,
        AppRuleEntity::class,
        AppUsageStateEntity::class,
        TaskEntity::class
    ],
    version = 7,
    exportSchema = true
)
abstract class ScrollGuardDatabase : RoomDatabase() {
    abstract fun appDao(): AppDao
    abstract fun ruleDao(): RuleDao
    abstract fun taskDao(): TaskDao

    companion object {
        @Volatile
        private var INSTANCE: ScrollGuardDatabase? = null

        /**
         * v6 -> v7: Personal Edition (docs/release/FAMILY_BACKUP_AND_RESTORE.md). Removes only data
         * that belonged to Family mode; every personal table and row is untouched:
         *  - drops parental_config and parental_app_restrictions (parent-managed limits are NOT
         *    converted into personal rules);
         *  - deletes parent-sourced rows from app_rules / app_usage_state (source = 'PARENT');
         *  - deletes PARENTAL_LIMIT entries from the local block-event log.
         * Personal rules, usage counters, cooldowns, tasks, groups, usage history and personal
         * block events are preserved (RoomMigrationTest.migrate6To7_*).
         */
        internal val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DELETE FROM `app_rules` WHERE `source` <> 'PERSONAL'")
                db.execSQL("DELETE FROM `app_usage_state` WHERE `source` <> 'PERSONAL'")
                db.execSQL("DELETE FROM `block_events` WHERE `blockMode` = 'PARENTAL_LIMIT'")
                // One More Minute: penalty stored in the same row as the cooldown it extends.
                db.execSQL("ALTER TABLE `app_usage_state` ADD COLUMN `penaltyAddedMs` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `app_usage_state` ADD COLUMN `penaltyAttempts` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("DROP TABLE IF EXISTS `parental_app_restrictions`")
                db.execSQL("DROP TABLE IF EXISTS `parental_config`")
            }
        }

        /** v5 -> v6: local personal tasks. All previous tables are untouched. */
        internal val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `personal_tasks` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `notes` TEXT,
                        `createdAt` INTEGER NOT NULL,
                        `scheduledAt` INTEGER NOT NULL,
                        `originalScheduledAt` INTEGER NOT NULL,
                        `nextReminderAt` INTEGER,
                        `status` TEXT NOT NULL,
                        `reminderMode` TEXT NOT NULL,
                        `snoozeCount` INTEGER NOT NULL,
                        `repeatRule` TEXT,
                        `acknowledgedAt` INTEGER,
                        `completedAt` INTEGER,
                        `lastDeliveredAt` INTEGER,
                        `scheduleRevision` INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_personal_tasks_nextReminderAt` ON `personal_tasks` (`nextReminderAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_personal_tasks_status` ON `personal_tasks` (`status`)")
            }
        }

        /**
         * v2 → v3: Creates the two new parental-control tables.
         * This is a real, additive migration — no data loss.
         */
        internal val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `parental_config` (
                        `id` INTEGER NOT NULL PRIMARY KEY,
                        `isPaired` INTEGER NOT NULL DEFAULT 0,
                        `familyId` TEXT,
                        `childUid` TEXT,
                        `parentUid` TEXT,
                        `childDeviceName` TEXT,
                        `globalEnabled` INTEGER NOT NULL DEFAULT 0,
                        `configVersion` INTEGER NOT NULL DEFAULT 0,
                        `lastSyncedAt` INTEGER NOT NULL DEFAULT 0,
                        `role` TEXT
                    )
                """.trimIndent())

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `parental_app_restrictions` (
                        `packageName` TEXT NOT NULL PRIMARY KEY,
                        `appName` TEXT NOT NULL,
                        `enabled` INTEGER NOT NULL DEFAULT 1,
                        `allowanceSeconds` INTEGER NOT NULL DEFAULT 3600,
                        `consumedSeconds` INTEGER NOT NULL DEFAULT 0,
                        `consumedEpochDay` INTEGER NOT NULL DEFAULT 0
                    )
                """.trimIndent())
            }
        }

        /**
         * v3 → v4: Adds app groups, custom cycle columns to monitored_apps, and block_events table.
         */
        internal val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `monitored_apps` ADD COLUMN `groupId` TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE `monitored_apps` ADD COLUMN `customFreeSec` INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE `monitored_apps` ADD COLUMN `customLockSec` INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE `monitored_apps` ADD COLUMN `customAllowSec` INTEGER DEFAULT NULL")

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `app_groups` (
                        `id` TEXT NOT NULL PRIMARY KEY,
                        `name` TEXT NOT NULL,
                        `freeDurationSec` INTEGER NOT NULL DEFAULT 1800,
                        `lockDurationSec` INTEGER NOT NULL DEFAULT 600,
                        `allowDurationSec` INTEGER NOT NULL DEFAULT 120,
                        `colorHex` TEXT NOT NULL DEFAULT '#1A73E8'
                    )
                """.trimIndent())

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `block_events` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `packageName` TEXT NOT NULL,
                        `appName` TEXT NOT NULL,
                        `timestamp` INTEGER NOT NULL,
                        `dateEpochDay` INTEGER NOT NULL,
                        `blockMode` TEXT NOT NULL
                    )
                """.trimIndent())
            }
        }

        /**
         * v4 -> v5: per-app rule engine tables + parental same-day bonus. Purely additive — no
         * existing table is rebuilt or emptied, so usage history, monitored apps, groups, block
         * events and parental config/consumption all survive (verified by RoomMigrationTest).
         */
        internal val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `parental_app_restrictions` ADD COLUMN `bonusSeconds` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `parental_app_restrictions` ADD COLUMN `bonusEpochDay` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `parental_app_restrictions` ADD COLUMN `dailyLimitEnabled` INTEGER NOT NULL DEFAULT 1")
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `app_rules` (
                        `packageName` TEXT NOT NULL,
                        `source` TEXT NOT NULL,
                        `ruleType` TEXT NOT NULL,
                        `appName` TEXT NOT NULL,
                        `usageAllowanceMs` INTEGER,
                        `cooldownMs` INTEGER,
                        `dailyAllowanceMs` INTEGER,
                        `scheduleSpec` TEXT,
                        `updatedAtWallMs` INTEGER NOT NULL,
                        PRIMARY KEY(`packageName`, `source`, `ruleType`)
                    )
                """.trimIndent())
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `app_usage_state` (
                        `packageName` TEXT NOT NULL,
                        `source` TEXT NOT NULL,
                        `cycleUsedMs` INTEGER NOT NULL,
                        `cycleIndex` INTEGER NOT NULL,
                        `cooldownStartElapsedMs` INTEGER,
                        `cooldownEndElapsedMs` INTEGER,
                        `cooldownEndWallMs` INTEGER,
                        `cooldownBootCount` INTEGER,
                        `dailyUsedMs` INTEGER NOT NULL,
                        `dailyEpochDay` INTEGER NOT NULL,
                        `updatedAtWallMs` INTEGER NOT NULL,
                        PRIMARY KEY(`packageName`, `source`)
                    )
                """.trimIndent())
            }
        }

        fun getDatabase(context: Context): ScrollGuardDatabase {
            // Double-checked: without the re-check inside the lock the accessibility service,
            // EnforcementCoordinator and MainActivity racing at process start could each build an
            // instance. Device finding (HyperOS 3): the coordinator then observed one instance's
            // invalidation tracker while rule edits were written through another, so an edited
            // rule never reached the engine until the next process start.
            return INSTANCE ?: synchronized(this) {
                INSTANCE?.let { return it }
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    ScrollGuardDatabase::class.java,
                    "scrollguard_db"
                )
                    // Scoped to the specific, disclosed v1 jump (see the class doc comment
                    // above) rather than the blanket, version-agnostic
                    // fallbackToDestructiveMigration() — that form would silently wipe personal
                    // rules and tasks if a future migration is ever forgotten, instead of
                    // crashing loudly and surfacing the bug.
                    .fallbackToDestructiveMigrationFrom(1)
                    .addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
