/**
 * HANDOFF NOTE FOR CLAUDE CODE (Core Engineering Lead):
 * Core owns App Discovery per CORE_API_CONTRACT.md §10.1 and §5.2.
 * Claude has authored `com.scrollguard.apps.InstalledAppRepository` in `feature/sg-core`.
 * This implementation and its unit tests are preserved here for Claude's review and ownership transfer.
 */
package com.scrollguard

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Process
import android.os.UserManager

data class DiscoveredApp(
    val packageName: String,
    val label: String,
    val icon: Drawable? = null,
    val applicationInfo: ApplicationInfo? = null
)

/**
 * Robust discovery helper for user-facing applications on the device.
 *
 * Resolves the common Android 11+ issue where pre-installed, system, or alias-based apps
 * (such as YouTube, Google Search, Chrome) are omitted by basic queryIntentActivities(intent, 0)
 * calls due to MATCH_DEFAULT_ONLY filtering and package-visibility restrictions.
 */
object AppDiscovery {

    fun getLaunchableApps(context: Context): List<DiscoveredApp> {
        val pm = context.packageManager
        val selfPackage = context.packageName
        val discovered = LinkedHashMap<String, DiscoveredApp>()

        // 1. Primary approach: LauncherApps API (API 21+)
        // Designed specifically for launchers & screen-time tools. Bypasses package visibility
        // restrictions for launchable components and natively includes work/managed profiles.
        try {
            val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
            val userManager = context.getSystemService(Context.USER_SERVICE) as? UserManager
            val profiles = userManager?.userProfiles ?: listOf(Process.myUserHandle())

            if (launcherApps != null) {
                for (profile in profiles) {
                    val activityList = launcherApps.getActivityList(null, profile)
                    for (activity in activityList) {
                        val appInfo = activity.applicationInfo
                        val pkg = appInfo.packageName
                        if (pkg != selfPackage && !discovered.containsKey(pkg)) {
                            val icon = try {
                                activity.getBadgedIcon(0)
                            } catch (_: Exception) {
                                null
                            }
                            discovered[pkg] = DiscoveredApp(
                                packageName = pkg,
                                label = activity.label.toString(),
                                icon = icon,
                                applicationInfo = appInfo
                            )
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // Fall through to PackageManager approach if LauncherApps encounters any restriction
        }

        // 2. Secondary approach: PackageManager.queryIntentActivities with MATCH_ALL
        // Query both CATEGORY_LAUNCHER and CATEGORY_INFO
        val categories = listOf(Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_INFO)
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PackageManager.MATCH_ALL
        } else {
            0
        }

        for (category in categories) {
            try {
                val intent = Intent(Intent.ACTION_MAIN).addCategory(category)
                val resolveInfos = pm.queryIntentActivities(intent, flags)
                for (ri in resolveInfos) {
                    val appInfo = ri.activityInfo?.applicationInfo ?: continue
                    val pkg = appInfo.packageName
                    if (pkg != selfPackage && !discovered.containsKey(pkg)) {
                        val label = try {
                            pm.getApplicationLabel(appInfo).toString()
                        } catch (_: Exception) {
                            pkg
                        }
                        val icon = try {
                            pm.getApplicationIcon(appInfo)
                        } catch (_: Exception) {
                            null
                        }
                        discovered[pkg] = DiscoveredApp(
                            packageName = pkg,
                            label = label,
                            icon = icon,
                            applicationInfo = appInfo
                        )
                    }
                }
            } catch (_: Exception) {
                // Ignore query failures
            }
        }

        // 3. Fallback explicit check for common pre-installed apps that might use non-standard entry points
        val commonPackages = listOf(
            "com.google.android.youtube",
            "com.google.android.googlequicksearchbox",
            "com.android.chrome"
        )
        for (pkg in commonPackages) {
            if (pkg != selfPackage && !discovered.containsKey(pkg)) {
                try {
                    val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getApplicationInfo(pkg, 0)
                    }
                    if (appInfo.enabled) {
                        val label = pm.getApplicationLabel(appInfo).toString()
                        val icon = try {
                            pm.getApplicationIcon(appInfo)
                        } catch (_: Exception) {
                            null
                        }
                        discovered[pkg] = DiscoveredApp(
                            packageName = pkg,
                            label = label,
                            icon = icon,
                            applicationInfo = appInfo
                        )
                    }
                } catch (_: Exception) {
                    // App is not installed on this device
                }
            }
        }

        return discovered.values.toList()
    }
}
