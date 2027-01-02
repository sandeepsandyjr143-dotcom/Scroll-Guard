package com.scrollguard.data

import android.app.AlarmManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import com.scrollguard.engine.AppRule
import com.scrollguard.rules.AppRulesRepository
import com.scrollguard.tasks.ReminderMode
import com.scrollguard.tasks.TaskInput
import com.scrollguard.tasks.TaskRepository
import com.scrollguard.tasks.TaskSaveResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

/** Sahix brief §3: Delete All App Data returns MinuteMine to a clean first-launch state. */
@RunWith(RobolectricTestRunner::class)
class DeleteAllAppDataTest {
    private lateinit var ctx: Context

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        val exec = java.util.concurrent.Executors.newSingleThreadExecutor()
        runCatching {
            androidx.work.WorkManager.initialize(ctx, Configuration.Builder().setExecutor(exec).setTaskExecutor(exec).build())
        }
        Shadows.shadowOf(ctx as android.app.Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    @Test fun everythingStoredOnTheDeviceIsGone() = runBlocking {
        // Something of every kind: a rule, a scheduled task (alarm), preferences, a cache file.
        com.scrollguard.commitment.CommitmentSettings.setMode(ctx, com.scrollguard.commitment.CommitmentSettings.Mode.OFF)
        assertTrue(AppRulesRepository.applySelection(ctx, linkedMapOf("com.instagram.android" to "Instagram"),
            mapOf("com.instagram.android" to AppRule.UsageCycle(10 * 60_000L, 5 * 60_000L))).ok)
        val now = System.currentTimeMillis()
        val saved = TaskRepository(ctx).create(TaskInput("Revise", null, now + 3_600_000L, ReminderMode.ATTENTION), now)
        assertTrue(saved.toString(), saved is TaskSaveResult.Saved)
        val alarms = Shadows.shadowOf(ctx.getSystemService(AlarmManager::class.java))
        assertTrue("task alarm scheduled", alarms.scheduledAlarms.isNotEmpty())
        ctx.getSharedPreferences("minutemine_sleep_ui_prefs", Context.MODE_PRIVATE).edit().putBoolean("x", true).commit()
        java.io.File(ctx.cacheDir, "c.tmp").writeText("x")

        val r = LocalDataEraser.erase(ctx, LocalDataEraser.Scope.ALL)

        assertTrue("failed parts: ${r.failedParts}", r.ok)
        assertEquals(emptyList<Any>(), TaskRepository(ctx).all())
        assertTrue("rules gone", !AppRulesRepository.hasPersonalRules(ctx))
        assertTrue("task alarm cancelled", alarms.scheduledAlarms.isEmpty())
        val prefs = java.io.File(ctx.applicationInfo.dataDir, "shared_prefs").listFiles().orEmpty().map { it.name }
        assertEquals("no preference files left", emptyList<String>(), prefs)
        assertTrue("cache empty", ctx.cacheDir.listFiles().orEmpty().isEmpty())
    }

    /** The deletion gate is process-wide and stays closed until restart; tests share a JVM. */
    @After fun reopenGate() = DataDeletionGate.resetForTest()

    @Test fun staleOperationsAfterDeletionCannotRecreateData() = runBlocking {
        val now = System.currentTimeMillis()
        assertTrue(TaskRepository(ctx).create(TaskInput("Old", null, now + 3_600_000L, ReminderMode.GENTLE), now) is TaskSaveResult.Saved)
        assertTrue(LocalDataEraser.erase(ctx, LocalDataEraser.Scope.ALL).ok)

        // What a late alarm, accessibility tick or notification action would try to write:
        val late = TaskRepository(ctx).create(TaskInput("Late", null, now + 7_200_000L, ReminderMode.GENTLE), now)
        assertTrue("task write refused after deletion: $late", late is TaskSaveResult.Rejected)
        com.scrollguard.TimerState.save(ctx)
        com.scrollguard.reporting.UsageHistoryStore.record(ctx, 1L, mapOf("com.example" to 60_000L), 1L)

        assertEquals(emptyList<Any>(), TaskRepository(ctx).all())
        val prefs = java.io.File(ctx.applicationInfo.dataDir, "shared_prefs").listFiles().orEmpty().map { it.name }
        assertEquals("nothing recreated", emptyList<String>(), prefs)
        assertTrue("alarms stay cancelled", Shadows.shadowOf(ctx.getSystemService(AlarmManager::class.java)).scheduledAlarms.isEmpty())
    }

    @Test fun historyScopeKeepsRules() = runBlocking {
        assertTrue("history only", "all_tables" !in LocalDataEraser.partsFor(LocalDataEraser.Scope.HISTORY))
        assertTrue("all_preferences" in LocalDataEraser.partsFor(LocalDataEraser.Scope.ALL))
        assertTrue("task_alarms" in LocalDataEraser.partsFor(LocalDataEraser.Scope.ALL))
        val all = LocalDataEraser.partsFor(LocalDataEraser.Scope.ALL)
        assertEquals("writers are quiesced first", "quiesce", all.first())
        assertEquals("deletion is verified last", "verify", all.last())
        assertTrue("work cancelled before tables are cleared", all.indexOf("background_work") < all.indexOf("all_tables"))
        assertTrue("alarms cancelled before task rows are cleared", all.indexOf("task_alarms") < all.indexOf("all_tables"))
    }
}
