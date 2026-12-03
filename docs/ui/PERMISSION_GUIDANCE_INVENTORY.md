# MinuteMine Permission Guidance Inventory

| Permission | Trigger Context | Disclosure & Guidance | Status |
| :--- | :--- | :--- | :--- |
| **Accessibility Service** | `SetupGuideActivity` (after Welcome/Experience) | Prominent in-app disclosure (`setup_step_accessibility_why`): explains foreground package detection, local processing, Family sharing if paired, and HyperOS/OEM Restricted Settings guidance (`setup_step_accessibility_why_may_be_restricted`). `Agree & open settings` / `Not now`. | Active & verified in `SetupGuideActivity` |
| **Usage Access** | `SetupGuideActivity` / `AppPickerActivity` | Explains local app-time measurement and recovery (`setup_step_usage_access_why`). Decline keeps app usable in degraded state. | Active |
| **Notifications** | `MainActivity` (after onboarding) / `SetupGuideActivity` | Explains timer status, protection alerts, and Family monitoring transparency (`setup_step_notifications_why`). | Active |
| **Battery / OEM Autostart** | `SetupGuideActivity` (OEM-conditional) | Shown only when battery optimization is active or on Xiaomi/Samsung/OnePlus (`setup_step_xiaomi_autostart_why`, etc.). | Active |
| **Display over other apps (`SYSTEM_ALERT_WINDOW`)** | Obsolete | Replaced by `TYPE_ACCESSIBILITY_OVERLAY` in `BlockerAccessibilityService.kt`; removed from `MainActivity` and hidden in `activity_setup_guide.xml`. | Removed from onboarding |
| **Camera** | `ParentalControlActivity` (only on Scan QR) | Requested only when parent taps `Scan QR code`; manual code entry remains available. | Active |
