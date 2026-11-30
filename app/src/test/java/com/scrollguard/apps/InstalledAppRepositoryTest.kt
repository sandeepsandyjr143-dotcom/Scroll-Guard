package com.scrollguard.apps

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class InstalledAppRepositoryTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        install("com.android.chrome", "Chrome", system = true)
        install("com.google.android.youtube", "YouTube", system = true)
        install("com.instagram.android", "Instagram", system = false)
        install("com.android.settings", "Settings", system = true)
        install("com.example.launcher", "My Launcher", system = false, home = true)
        installNoLauncher("com.example.backgroundonly")
        installDisabled("com.example.disabled")
    }

    private fun appInfo(pkg: String, system: Boolean) = ApplicationInfo().apply {
        packageName = pkg
        flags = if (system) ApplicationInfo.FLAG_SYSTEM else 0
        enabled = true
    }

    private fun install(pkg: String, label: String, system: Boolean, home: Boolean = false) {
        val pm = shadowOf(context.packageManager)
        val info = appInfo(pkg, system).apply { nonLocalizedLabel = label }
        pm.installPackage(PackageInfo().apply { packageName = pkg; applicationInfo = info })
        val component = ComponentName(pkg, "$pkg.Main")
        pm.addActivityIfNotPresent(component)
        pm.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            addCategory(Intent.CATEGORY_DEFAULT)
        })
        if (home) {
            pm.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME); addCategory(Intent.CATEGORY_DEFAULT)
            })
        }
    }

    private fun installNoLauncher(pkg: String) {
        shadowOf(context.packageManager).installPackage(PackageInfo().apply {
            packageName = pkg; applicationInfo = appInfo(pkg, false)
        })
    }

    private fun installDisabled(pkg: String) {
        install(pkg, "Disabled", system = false)
        shadowOf(context.packageManager).getInternalMutablePackageInfo(pkg).applicationInfo!!.enabled = false
    }

    @Test
    fun systemAppsWithLauncherEntry_likeChromeAndYouTube_areEligible() = runBlocking {
        val pkgs = InstalledAppRepository.getEligibleApps(context).map { it.packageName }
        assertTrue("Chrome missing: $pkgs", "com.android.chrome" in pkgs)
        assertTrue("YouTube missing: $pkgs", "com.google.android.youtube" in pkgs)
        assertTrue("com.instagram.android" in pkgs)
    }

    @Test
    fun exemptNonLaunchableAndDisabledAppsExcluded() = runBlocking {
        val pkgs = InstalledAppRepository.getEligibleApps(context).map { it.packageName }
        assertFalse("settings is exempt", "com.android.settings" in pkgs)
        assertFalse("self is exempt", context.packageName in pkgs)
        assertFalse("no launcher entry", "com.example.backgroundonly" in pkgs)
        assertFalse("disabled", "com.example.disabled" in pkgs)
    }

    @Test
    fun resultsAreDedupedAndSortedByLabel() = runBlocking {
        val apps = InstalledAppRepository.getEligibleApps(context)
        assertEquals(apps.map { it.packageName }.distinct(), apps.map { it.packageName })
        assertEquals(apps.sortedBy { it.label.lowercase() }, apps)
        assertTrue(apps.first { it.packageName == "com.android.chrome" }.isSystemApp)
    }

    @Test
    fun catalogPayloadContainsOnlyPackageAndLabel() = runBlocking {
        val payload = InstalledAppRepository.catalogPayload(context)
        assertTrue(payload.all { it.keys == setOf("packageName", "label") })
    }

    @Test
    fun staticExemptionsHold() {
        assertTrue(InstalledAppRepository.isExempt(context, "com.android.systemui"))
        assertTrue(InstalledAppRepository.isExempt(context, context.packageName))
        assertFalse(InstalledAppRepository.isExempt(context, "com.google.android.youtube"))
    }
}
