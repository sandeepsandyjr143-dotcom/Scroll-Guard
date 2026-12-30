package com.scrollguard.onboarding

import android.os.Build

enum class DeviceFamily(val displayName: String, val badgeLabel: String) {
    POCO_XIAOMI_REDMI("Xiaomi / Redmi / POCO (HyperOS / MIUI)", "Xiaomi / POCO"),
    ONEPLUS("OnePlus (OxygenOS)", "OnePlus"),
    OPPO_REALME("OPPO / Realme (ColorOS / Realme UI)", "OPPO / Realme"),
    SAMSUNG("Samsung (One UI)", "Samsung"),
    MOTOROLA("Motorola", "Motorola"),
    GOOGLE_PIXEL("Google Pixel", "Google Pixel"),
    VIVO_IQOO("Vivo / iQOO", "Vivo / iQOO"),
    OTHER("Other Android device", "Other Android")
}

data class GuideHighlight(
    val leftPct: Float,
    val topPct: Float,
    val widthPct: Float,
    val heightPct: Float
)

data class WalkthroughStep(
    val stepNumber: Int,
    val title: String,
    val instruction: String,
    val assetPath: String? = null,
    val highlight: GuideHighlight? = null
)

object DeviceGuideCatalog {

    private const val PREFS = "mm_device_guide"
    private const val KEY_FAMILY = "confirmed_family"

    /** The phone family the user confirmed (or corrected); null until confirmed once. */
    fun confirmedFamily(context: android.content.Context): DeviceFamily? =
        context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getString(KEY_FAMILY, null)
            ?.let { runCatching { DeviceFamily.valueOf(it) }.getOrNull() }

    fun confirmFamily(context: android.content.Context, family: DeviceFamily) {
        context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit()
            .putString(KEY_FAMILY, family.name).apply()
    }

    /** Confirmed choice first, live detection otherwise. */
    fun familyFor(context: android.content.Context): DeviceFamily = confirmedFamily(context) ?: detectDeviceFamily()

    fun detectDeviceFamily(): DeviceFamily {
        val mfg = Build.MANUFACTURER.lowercase()
        val brand = Build.BRAND.lowercase()
        return when {
            mfg in setOf("xiaomi", "redmi", "poco") || brand in setOf("xiaomi", "redmi", "poco") ->
                DeviceFamily.POCO_XIAOMI_REDMI
            mfg == "oneplus" || brand == "oneplus" -> DeviceFamily.ONEPLUS
            mfg in setOf("oppo", "realme") || brand in setOf("oppo", "realme") -> DeviceFamily.OPPO_REALME
            mfg == "samsung" || brand == "samsung" -> DeviceFamily.SAMSUNG
            mfg == "motorola" || brand == "motorola" -> DeviceFamily.MOTOROLA
            mfg == "google" || brand == "google" -> DeviceFamily.GOOGLE_PIXEL
            mfg in setOf("vivo", "iqoo") || brand in setOf("vivo", "iqoo") -> DeviceFamily.VIVO_IQOO
            else -> DeviceFamily.OTHER
        }
    }

    fun detectedDeviceSummary(): String =
        "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL} • Android ${Build.VERSION.RELEASE}"

    fun stepsFor(family: DeviceFamily): List<WalkthroughStep> = when (family) {
        DeviceFamily.POCO_XIAOMI_REDMI -> listOf(
            WalkthroughStep(1, "Open Downloaded apps", "In Accessibility settings, scroll down and tap Downloaded apps.", "guides/poco/poco_01_accessibility.webp", GuideHighlight(3f, 89.7f, 94f, 6.5f)),
            WalkthroughStep(2, "Select MinuteMine Blocker", "Find MinuteMine Blocker in the list and tap it.", "guides/poco/poco_02_downloaded_apps.webp", GuideHighlight(3f, 42.4f, 94f, 6.8f)),
            WalkthroughStep(3, "Review the service switch", "Read the description. Turn on Use MinuteMine Blocker only if you agree.", "guides/poco/poco_03_service_off.webp", GuideHighlight(3f, 17.5f, 94f, 6.3f)),
            WalkthroughStep(4, "Read Android's warning", "Read Android's full warning. Ask someone you trust if you need help, then decide whether to allow or cancel.", "guides/poco/poco_04_system_warning.webp", null)
        )
        DeviceFamily.ONEPLUS -> listOf(
            WalkthroughStep(1, "Open Downloaded apps", "In Accessibility settings, tap Downloaded apps.", "guides/oneplus/07_oneplus_accessibility.jpeg", GuideHighlight(3f, 64f, 94f, 8f)),
            WalkthroughStep(2, "Find MinuteMine Blocker", "Select MinuteMine Blocker from the Downloaded apps list.", "guides/oneplus/11_oneplus_downloaded_apps.jpeg", GuideHighlight(3f, 30.2f, 94f, 7.1f)),
            WalkthroughStep(3, "Review service access", "Review what MinuteMine accesses and enable the switch if you agree.", "guides/oneplus/09_oneplus_service_off.jpeg", GuideHighlight(3f, 13.5f, 94f, 7.1f)),
            WalkthroughStep(4, "Read Android's warning", "Read the complete Android warning before choosing Allow or Deny.", "guides/oneplus/10_oneplus_system_warning.jpeg", null),
            WalkthroughStep(5, "Return to MinuteMine", "Once enabled, return to MinuteMine to verify the live connection.", "guides/oneplus/13_oneplus_service_on.jpeg", null)
        )
        DeviceFamily.MOTOROLA -> listOf(
            WalkthroughStep(1, "Find MinuteMine Blocker", "In Accessibility settings, find MinuteMine Blocker under Downloaded apps and tap it.", "guides/moto/01_moto_accessibility_off.jpeg", GuideHighlight(3f, 33.1f, 94f, 7.5f)),
            WalkthroughStep(2, "Restricted setting note", "If Android shows 'Restricted setting', open App info → ⋮ menu → Allow restricted settings.", "guides/moto/02_moto_restricted_setting.jpeg", null),
            WalkthroughStep(3, "Review and decide", "Review the description and turn on Use MinuteMine Blocker only if you agree.", "guides/moto/03_moto_service_off.jpeg", GuideHighlight(3f, 12f, 94f, 7.8f)),
            WalkthroughStep(4, "Confirm in MinuteMine", "Return to MinuteMine and tap Check permission to verify connection.", "guides/moto/04_moto_service_on.jpeg", null)
        )
        DeviceFamily.SAMSUNG -> listOf(
            WalkthroughStep(1, "Open Installed apps", "In Settings → Accessibility, tap Installed apps."),
            WalkthroughStep(2, "Select MinuteMine Blocker", "Tap MinuteMine Blocker from the list of installed services."),
            WalkthroughStep(3, "Review & decide", "Read Android's permission disclosure and turn on the switch if you agree."),
            WalkthroughStep(4, "Verify connection", "Return to MinuteMine and tap Check permission.")
        )
        DeviceFamily.OPPO_REALME -> listOf(
            WalkthroughStep(1, "Open Downloaded apps", "In Settings → Additional settings → Accessibility, tap Downloaded apps."),
            WalkthroughStep(2, "Select MinuteMine Blocker", "Tap MinuteMine Blocker in the list."),
            WalkthroughStep(3, "Review & decide", "Read the Android permission warning and enable if you agree."),
            WalkthroughStep(4, "Verify connection", "Return to MinuteMine and tap Check permission.")
        )
        DeviceFamily.GOOGLE_PIXEL -> listOf(
            WalkthroughStep(1, "Find MinuteMine Blocker", "In Settings → Accessibility, scroll to Downloaded apps and tap MinuteMine Blocker."),
            WalkthroughStep(2, "Enable if you agree", "Review the disclosure, read Android's warning, and decide whether to allow."),
            WalkthroughStep(3, "Verify connection", "Return to MinuteMine and tap Check permission.")
        )
        DeviceFamily.VIVO_IQOO -> listOf(
            WalkthroughStep(1, "Open Accessibility", "Open Settings → Shortcuts & accessibility → Accessibility."),
            WalkthroughStep(2, "Select MinuteMine Blocker", "Open Downloaded services → MinuteMine Blocker."),
            WalkthroughStep(3, "Review & verify", "Read Android's warning, enable if you agree, then return and tap Check permission.")
        )
        DeviceFamily.OTHER -> listOf(
            WalkthroughStep(1, "Open Accessibility settings", "Tap Open Settings below, or search 'Accessibility' in your phone's Settings app."),
            WalkthroughStep(2, "Find Downloaded / Installed apps", "Look for Downloaded apps or Installed services and select MinuteMine Blocker."),
            WalkthroughStep(3, "Review Android's warning", "Read the full system warning and decide whether to allow. Return and tap Check permission.")
        )
    }

    /**
     * Reliability settings per device family (hardening brief §16–§17), shown after Accessibility
     * is on. These are the user's own phone settings; MinuteMine never changes them itself and
     * cannot read most of them, so the guide never claims they are set. Menu names differ between
     * OS versions: each list ends with that caveat. Device-verified for: none yet (owner POCO F6
     * validation pending: device tests in docs/release/MINUTEMINE_FINAL_RELEASE_AUDIT.md).
     */
    fun reliabilitySteps(family: DeviceFamily): List<String> = when (family) {
        DeviceFamily.POCO_XIAOMI_REDMI -> listOf(
            "Lock MinuteMine in Recents: open Recents, press and hold the MinuteMine card, tap the lock. Otherwise \"Clear all\" closes MinuteMine and Android keeps its Accessibility service off until you turn it on again.",
            "App info › Autostart: on.",
            "App info › Battery saver: No restrictions.",
            "App info › Other permissions: allow \"Display pop-up windows while running in the background\" and \"Show on Lock screen\", so the full block screen and task reminders can appear.",
            "App info › Notifications: allow Floating notifications and Lock screen notifications for task reminders.",
            "Menu names can differ between HyperOS / MIUI versions."
        )
        DeviceFamily.ONEPLUS, DeviceFamily.OPPO_REALME -> listOf(
            "App info › Battery usage: allow background activity (or \"Don't optimise\").",
            "Lock MinuteMine in Recents (press and hold its card › Lock) so clearing Recents does not close it.",
            "App info › Notifications: allow banners / pop-up notifications for task reminders.",
            "Menu names can differ between OxygenOS / ColorOS / Realme UI versions."
        )
        DeviceFamily.SAMSUNG -> listOf(
            "Settings › Battery › Background usage limits: make sure MinuteMine is not in Sleeping or Deep sleeping apps.",
            "App info › Battery: Unrestricted.",
            "App info › Notifications: allow pop-up style notifications for task reminders.",
            "Menu names can differ between One UI versions."
        )
        DeviceFamily.VIVO_IQOO -> listOf(
            "Settings › Battery › Background power consumption management: allow MinuteMine.",
            "Allow Autostart for MinuteMine, and lock it in Recents.",
            "Menu names can differ between Funtouch OS / OriginOS versions."
        )
        DeviceFamily.MOTOROLA, DeviceFamily.GOOGLE_PIXEL, DeviceFamily.OTHER -> listOf(
            "App info › App battery usage: Unrestricted (or turn off battery optimisation for MinuteMine).",
            "Android 14 and later: allow full-screen notifications for MinuteMine if you want task reminders to fill the screen on the lock screen.",
            "Menu names can differ between Android versions."
        )
    }
}
