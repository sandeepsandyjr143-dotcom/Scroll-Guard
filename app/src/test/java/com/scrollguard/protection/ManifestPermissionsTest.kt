package com.scrollguard.protection

import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** DEC04 §9: permissions removed as unnecessary must not silently return. */
@RunWith(RobolectricTestRunner::class)
class ManifestPermissionsTest {
    @Test fun systemAlertWindowIsNotRequested() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        @Suppress("DEPRECATION")
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_PERMISSIONS)
        val requested = info.requestedPermissions?.toList().orEmpty()
        assertFalse(requested.toString(), "android.permission.SYSTEM_ALERT_WINDOW" in requested)
    }
}
