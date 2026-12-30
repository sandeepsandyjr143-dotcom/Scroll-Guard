package com.scrollguard.protection

import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Personal Edition permission contract (permission list in docs/release/MINUTEMINE_FINAL_RELEASE_AUDIT.md): removed
 *  permissions must not silently return through code or a library merge. */
@RunWith(RobolectricTestRunner::class)
class ManifestPermissionsTest {
    private fun requested(): List<String> {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        @Suppress("DEPRECATION")
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_PERMISSIONS)
        return info.requestedPermissions?.toList().orEmpty()
    }

    /**
     * Owner decision 2026-12-27: SYSTEM_ALERT_WINDOW ("Display over other apps", user-granted) is
     * requested ONLY so a due attention task reminder can open its own screen from the background
     * (TaskAttention.showBlockingReminder). The app must never draw its own windows over other
     * apps with it: no TYPE_APPLICATION_OVERLAY / TYPE_PHONE / TYPE_SYSTEM_ALERT anywhere.
     */
    @Test fun systemAlertWindowRequestedOnlyForBlockingRemindersNeverForOverlayWindows() {
        org.junit.Assert.assertTrue(requested().toString(), "android.permission.SYSTEM_ALERT_WINDOW" in requested())
        val src = java.io.File("src/main/java").takeIf { it.isDirectory } ?: java.io.File("app/src/main/java")
        val offenders = src.walkTopDown().filter { it.extension == "kt" || it.extension == "java" }
            .filter { f -> listOf("TYPE_APPLICATION_OVERLAY", "TYPE_SYSTEM_ALERT", "TYPE_PHONE").any { f.readText().contains(it) } }
            .map { it.name }.toList()
        assertEquals("overlay window types used in: $offenders", emptyList<String>(), offenders)
    }

    @Test fun personalEditionRequestsNoNetworkCameraBluetoothLocationOrAdmin() {
        val forbidden = listOf(
            "android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.ACCESS_WIFI_STATE", "android.permission.CHANGE_WIFI_STATE",
            "android.permission.CHANGE_WIFI_MULTICAST_STATE", "android.permission.NEARBY_WIFI_DEVICES",
            "android.permission.BLUETOOTH", "android.permission.BLUETOOTH_ADMIN", "android.permission.BLUETOOTH_CONNECT",
            "android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_ADVERTISE", "android.permission.CAMERA",
            "android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION",
            "android.permission.QUERY_ALL_PACKAGES", "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
            "android.permission.USE_EXACT_ALARM", "android.permission.READ_CONTACTS", "android.permission.READ_SMS",
            "android.permission.READ_CALL_LOG", "android.permission.RECORD_AUDIO",
            "com.google.android.gms.permission.AD_ID", "android.permission.USE_FULL_SCREEN_INTENT"
        )
        val present = forbidden.filter { it in requested() }
        assertEquals("forbidden permissions present: $present", emptyList<String>(), present)
    }

    /** 1.0 Play build: application id com.sahix.minutemine; no full-screen intent anywhere. */
    @Test fun sahixApplicationIdAndNoFullScreenIntent() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals("com.sahix.minutemine", ctx.packageName)
        val src = java.io.File("src/main/java").takeIf { it.isDirectory } ?: java.io.File("app/src/main/java")
        val offenders = src.walkTopDown().filter { it.extension == "kt" }.filter { it.readText().contains("setFullScreenIntent(") }.map { it.name }.toList()
        assertEquals(emptyList<String>(), offenders)
    }

    /** No backup anywhere: allowBackup off, and Android 12+ cloud backup / device transfer excluded. */
    @Test fun appDataIsNeverBackedUpOrTransferred() {
        val info = ApplicationProvider.getApplicationContext<android.content.Context>().applicationInfo
        assertEquals(0, info.flags and android.content.pm.ApplicationInfo.FLAG_ALLOW_BACKUP)
        val main = java.io.File("src/main").takeIf { it.isDirectory } ?: java.io.File("app/src/main")
        org.junit.Assert.assertTrue(java.io.File(main, "AndroidManifest.xml").readText()
            .contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""))
        val rules = java.io.File(main, "res/xml/data_extraction_rules.xml").readText()
        for (section in listOf("cloud-backup", "device-transfer")) {
            val body = rules.substringAfter("<$section>").substringBefore("</$section>")
            for (domain in listOf("root", "file", "database", "sharedpref", "external"))
                org.junit.Assert.assertTrue("$section excludes $domain", body.contains("<exclude domain=\"$domain\" path=\".\" />"))
        }
    }

    @Test fun noDeviceAdminReceiverOrFamilyComponents() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        @Suppress("DEPRECATION")
        val info = ctx.packageManager.getPackageInfo(ctx.packageName,
            PackageManager.GET_RECEIVERS or PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES)
        val names = (info.receivers.orEmpty().map { it.name } + info.activities.orEmpty().map { it.name } +
            info.services.orEmpty().map { it.name })
        val family = names.filter { n ->
            listOf("AdminReceiver", "Parental", "Nearby", "Family", "firebase", "Firebase").any { n.contains(it) }
        }
        assertEquals(emptyList<String>(), family)
    }
}
