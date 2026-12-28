# MinuteMine Personal Edition — Final Screen Inventory

Branch: `feature/mm-ui-final-20261228` (based on `hardening/final-production-20261224` @ `278201c`).

| Screen | Activity / Layout | Theme | Status |
|---|---|---|---|
| Welcome | `WelcomeActivity` / `activity_welcome.xml` | DayNight | Preserved |
| Personalization / Goal | `PersonalizationActivity` / `activity_personalization.xml` | DayNight | Preserved |
| Accessibility Intro | `AccessibilityIntroActivity` / `activity_accessibility_intro.xml` | DayNight | Preserved |
| Accessibility Walkthrough | `AccessibilityWalkthroughActivity` / `activity_accessibility_walkthrough.xml` | DayNight | Preserved |
| OEM Reliability Checklist | `ReliabilityGuideActivity` / `activity_reliability_guide.xml` | DayNight | **Added** (`DeviceGuideCatalog.reliabilitySteps`) |
| Setup Guide | `SetupGuideActivity` / `activity_setup_guide.xml` | DayNight | Preserved |
| Home Dashboard | `MainActivity` / `activity_main.xml` | DayNight | Hardened (live `SleepModeController` card, 5-tab nav) |
| Apps Tab | `MainActivity` / `activity_main.xml` | DayNight | Preserved |
| App Picker | `AppPickerActivity` / `activity_app_picker.xml` | DayNight | Preserved |
| App Rule Editor | `AppTimerSettingsDialog` / `dialog_app_timer_settings.xml` | DayNight | Includes expandable One More Minute |
| App Groups | `AppGroupsActivity` / `activity_app_groups.xml` | DayNight | Preserved |
| Sleep Mode | `SleepModeActivity` / `activity_sleep_mode.xml` | DayNight | Hardened (`SleepSettingsGate`, bottom sheet confirmation, live banners) |
| Sleep End Confirmation | `sheet_sleep_end_confirm.xml` | DayNight | Restyled to Sleep bottom sheet (`core_sleep_*` strings) |
| Sleep Time / Options / Allowed | `SleepBottomSheets.kt` / `sheet_sleep_*.xml` | DayNight | Preserved |
| Sleep Onboarding | `SleepOnboardingActivity` / `activity_sleep_onboarding.xml` | Night | Preserved |
| Good Morning Report | `SleepMorningReportActivity` / `activity_sleep_morning_report.xml` | DayNight | Neutral `report_attempts`, honest non-biological wording |
| Blocker (Standard + Sleep) | `BlockActivity` / `activity_block.xml` | Night (`#14171B`) | Preserved + `PersonalMessages.SLEEP` + exhausted state |
| Commitment Verification (5Q / 10Q) | `PinActivity` / `activity_pin.xml` | DayNight / Night for Sleep | `FLAG_SECURE`, dynamic `s.total`, orange selection states, Sleep night palette |
| Tasks | `TasksActivity` / `activity_tasks.xml` | DayNight | Preserved |
| Task Full-Screen Reminder | `TaskReminderActivity` / `activity_task_reminder.xml` | DayNight | Preserved (owner-decided blocking attention behavior in `278201c`) |
| Insights | `UsageStatsActivity` / `activity_usage_stats.xml` | DayNight | Preserved |
| Settings | `SettingsActivity` / `activity_settings.xml` | DayNight | Added Background reliability row; Family rows removed |
| Quiet Notifications | `QuietNotificationSettingsActivity` / `activity_quiet_notifications.xml` | DayNight | Preserved |
| Personal Promise | `PersonalPromiseActivity` / `activity_personal_promise.xml` | DayNight | Preserved (local-only) |
| Privacy Centre | `PrivacyCentreActivity` / `activity_privacy_centre.xml` | DayNight | Uses `LocalDataEraser.Scope.HISTORY`, updated copy |
