package com.scrollguard.migration

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Owner-reported defect: "This phone is managed by MinuteMine Family" kept reappearing. */
@RunWith(RobolectricTestRunner::class)
class LegacyFamilyCleanupTest {
    private lateinit var ctx: Context
    private lateinit var nm: NotificationManager

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        org.robolectric.shadows.ShadowLog.stream = System.out
        // On a device WorkManager is always initialised (androidx.startup); do the same here so the
        // "work" step runs for real instead of failing on a missing test environment.
        runCatching {
            androidx.work.WorkManager.initialize(ctx,
                androidx.work.Configuration.Builder()
                    .setExecutor(java.util.concurrent.Executors.newSingleThreadExecutor())
                    .setTaskExecutor(java.util.concurrent.Executors.newSingleThreadExecutor()).build())
        } // already initialised by an earlier test in this JVM: fine
        nm = ctx.getSystemService(NotificationManager::class.java)
        ctx.getSharedPreferences("mm_personal_edition", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun seedCombinedBuildLeftovers() {
        nm.createNotificationChannel(NotificationChannel("family_managed", "Family", NotificationManager.IMPORTANCE_LOW))
        nm.notify(LegacyFamilyCleanup.FAMILY_NOTICE_ID, Notification.Builder(ctx, "family_managed")
            .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("This phone is managed by MinuteMine Family").build())
        ctx.getSharedPreferences("mm_nearby_child", Context.MODE_PRIVATE).edit().putString("secret", "x").commit()
        ctx.getSharedPreferences("mm_family_link", Context.MODE_PRIVATE).edit().putString("mode", "NEARBY_ONLY").commit()
        ctx.getSharedPreferences("sg_icons_fam1", Context.MODE_PRIVATE).edit().putInt("a", 1).commit()
        // Personal data that must survive
        ctx.getSharedPreferences("mm_commitment", Context.MODE_PRIVATE).edit().putBoolean("enabled", true).commit()
        ctx.getSharedPreferences("minutemine_onboarding", Context.MODE_PRIVATE).edit().putString("profile", "STUDENT").commit()
        nm.createNotificationChannel(NotificationChannel("personal_tasks_attention", "Attention reminders", NotificationManager.IMPORTANCE_HIGH))
        nm.notify(42, Notification.Builder(ctx, "personal_tasks_attention")
            .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Book tickets").build())
    }

    @Test fun upgradeRemovesFamilyNotificationChannelAndState_butNotPersonalData() {
        seedCombinedBuildLeftovers()
        LegacyFamilyCleanup.run(ctx, force = true)

        val active = shadowOf(nm).allNotifications
        assertTrue("family notice cancelled", active.none { it.channelId == "family_managed" })
        assertNull(nm.getNotificationChannel("family_managed"))
        assertTrue("task reminder untouched", active.any { it.channelId == "personal_tasks_attention" })

        assertFalse(ctx.getSharedPreferences("mm_nearby_child", Context.MODE_PRIVATE).contains("secret"))
        assertFalse(ctx.getSharedPreferences("mm_family_link", Context.MODE_PRIVATE).contains("mode"))
        assertFalse(ctx.getSharedPreferences("sg_icons_fam1", Context.MODE_PRIVATE).contains("a"))
        assertTrue(ctx.getSharedPreferences("mm_commitment", Context.MODE_PRIVATE).getBoolean("enabled", false))
        assertEquals("STUDENT", ctx.getSharedPreferences("minutemine_onboarding", Context.MODE_PRIVATE).getString("profile", null))

        assertTrue(LegacyFamilyCleanup.isDone(ctx))
        assertTrue("explained once", LegacyFamilyCleanup.consumeNotice(ctx))
        assertFalse(LegacyFamilyCleanup.consumeNotice(ctx))
    }

    @Test fun personalOnlyInstall_noNotice() {
        LegacyFamilyCleanup.run(ctx, force = true)
        assertTrue(LegacyFamilyCleanup.isDone(ctx))
        assertFalse(LegacyFamilyCleanup.consumeNotice(ctx))
    }

    @Test fun stepTracking_onlyUnfinishedStepsRetried() {
        assertEquals(LegacyFamilyCleanup.STEPS, LegacyFamilyCleanup.pendingSteps(emptySet()))
        assertEquals(listOf("keystore"), LegacyFamilyCleanup.pendingSteps(
            LegacyFamilyCleanup.STEPS.toSet() - "keystore"))
        assertTrue(LegacyFamilyCleanup.pendingSteps(LegacyFamilyCleanup.STEPS.toSet()).isEmpty())
    }

    @Test fun pureSelectors_neverMatchPersonalPrefs() {
        val personal = listOf("mm_commitment", "mm_commitment_state", "sg_enforcement", "sg_state", "minutemine_onboarding",
            "minutemine_ui_prefs", "minutemine_motivation_prefs", "sg_motivation", "sg_setup", "sg_trusted_clock",
            "mm_device_guide", "sg_usage_history", "sg_emergency", "mm_personal_edition")
        assertTrue(LegacyFamilyCleanup.prefsToDelete(personal).isEmpty())
        assertFalse(LegacyFamilyCleanup.hadFamilyState(personal))
        assertEquals(listOf("mm_sync_health", "sg_icons_x", "com.google.firebase.auth.api.Store.W0RFRkFVTFRd"),
            LegacyFamilyCleanup.prefsToDelete(listOf("mm_sync_health", "sg_icons_x", "sg_state", "com.google.firebase.auth.api.Store.W0RFRkFVTFRd")))
    }
}
