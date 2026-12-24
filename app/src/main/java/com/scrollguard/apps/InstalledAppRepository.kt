package com.scrollguard.apps

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Process
import android.os.SystemClock
import android.telecom.TelecomManager
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class InstalledApp(val packageName: String, val label: String, val isSystemApp: Boolean)

/**
 * Single source of truth for "which apps can be restricted" — used by the local selector, the
 * child catalog pushed to the parent, and (via that catalog) the parent's remote selector.
 *
 * Discovery: [LauncherApps.getActivityList] for the *current* user/profile (the documented API
 * for launchable apps; it includes system apps with a launcher entry such as Chrome/YouTube and
 * activity-aliases), unioned with PackageManager MAIN/LAUNCHER resolution as a fallback for OEM
 * builds where LauncherApps misbehaves. Both are covered by the manifest's LAUNCHER `<queries>`,
 * so no QUERY_ALL_PACKAGES permission is needed or requested. Work-profile/private-space apps are
 * deliberately excluded (different user; this app does not manage other profiles).
 *
 * Exempt packages (never listed, never blocked) — see contract §3.2: ScrollGuard, the current
 * default launcher, System UI, Settings, package installer / permission controller, the default
 * dialer and emergency apps. Blocking any of these could make the device unusable or prevent the
 * user from reaching legitimate Android controls.
 */
object InstalledAppRepository {
    private const val TAG = "InstalledAppRepository"
    private const val EXEMPT_CACHE_MS = 60_000L

    private val STATIC_EXEMPT = setOf(
        "com.android.systemui",
        "com.android.settings",
        "com.google.android.packageinstaller",
        "com.android.packageinstaller",
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller",
        "com.android.emergency",
        "com.google.android.apps.safetyhub",
        "com.android.phone",
        "com.android.server.telecom"
    )

    @Volatile private var exemptCache: Set<String> = emptySet()
    @Volatile private var exemptCachedAt = Long.MIN_VALUE

    /** Cheap enough to call per accessibility event (cached ~60 s). */
    fun isExempt(context: Context, packageName: String): Boolean =
        packageName in STATIC_EXEMPT || packageName in exemptPackages(context)

    fun exemptPackages(context: Context): Set<String> {
        val now = SystemClock.elapsedRealtime()
        if (now - exemptCachedAt < EXEMPT_CACHE_MS && exemptCache.isNotEmpty()) return exemptCache
        val pm = context.packageManager
        val dynamic = buildSet {
            addAll(STATIC_EXEMPT)
            add(context.packageName)
            try {
                val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                pm.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
                    ?.takeIf { it != "android" }?.let(::add)
                // Every installed launcher, not only the default: OEM launchers ship companion
                // HOME packages, and a fallback/secondary launcher must never be blocked.
                pm.queryIntentActivities(home, 0).forEach { ri ->
                    ri.activityInfo?.packageName?.takeIf { it != "android" }?.let(::add)
                }
            } catch (e: Exception) { Log.w(TAG, "Launcher resolution failed", e) }
            try {
                (context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager)?.defaultDialerPackage?.let(::add)
            } catch (e: Exception) { Log.w(TAG, "Default dialer resolution failed", e) }
        }
        exemptCache = dynamic
        exemptCachedAt = now
        return dynamic
    }

    suspend fun getEligibleApps(context: Context): List<InstalledApp> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val exempt = exemptPackages(context)
        val found = LinkedHashMap<String, InstalledApp>()

        fun add(info: ApplicationInfo, label: CharSequence?) {
            val pkg = info.packageName
            if (pkg in exempt || pkg in found || !info.enabled) return
            val isSystem = info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            val name = label?.toString()?.takeIf { it.isNotBlank() }
                ?: runCatching { pm.getApplicationLabel(info).toString() }.getOrDefault(pkg)
            found[pkg] = InstalledApp(pkg, name, isSystem)
        }

        try {
            val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
            launcherApps?.getActivityList(null, Process.myUserHandle())?.forEach { add(it.applicationInfo, it.label) }
        } catch (e: Exception) {
            Log.w(TAG, "LauncherApps query failed; falling back to PackageManager", e)
        }
        try {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(intent, PackageManager.MATCH_ALL).forEach { ri ->
                ri.activityInfo?.applicationInfo?.let { add(it, ri.loadLabel(pm)) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "PackageManager launcher query failed", e)
        }
        found.values.sortedBy { it.label.lowercase() }
    }

    fun loadIcon(context: Context, packageName: String): Drawable? =
        try { context.packageManager.getApplicationIcon(packageName) } catch (e: Exception) { null }
}
