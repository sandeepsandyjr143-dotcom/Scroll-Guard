> **Superseded for the Personal Edition (2026-12-23).** This file describes the combined Personal + Family build. For the Personal Edition use PERSONAL_EDITION_MASTER.md, PLAY_STORE_SUBMISSION.md and OWNER_ACTIONS_REQUIRED.md. Family, Firebase and pairing content here is historical.

# 06 — Permission justification matrix

Covers `PERMISSION_JUSTIFICATION_MATRIX.md`, `PLAY_PERMISSION_DECLARATIONS.md`, `MERGED_MANIFEST_AUDIT.md` (merged-manifest results: see section at end, filled from the release build).

| Permission | Source | Feature | Runtime request | Optional | Denial / revocation | Play declaration | Personal flavor |
|---|---|---|---|---|---|---|---|
| BIND_ACCESSIBILITY_SERVICE (service) | app | Detect foreground app/windows to block | User enables in Settings after disclosure | Required for blocking | Limits saved, not enforced; warning notification | **Accessibility declaration + video** | kept |
| PACKAGE_USAGE_STATS | app | Accurate usage after restart; own-usage insights | Special access (Settings) | Optional | Unobserved time not charged | Possibly asked in Console (verify) | kept |
| FOREGROUND_SERVICE, _SPECIAL_USE | app | `TimerService` during a user-started focus session | none | — | — | **FGS declaration (specialUse)** | kept |
| POST_NOTIFICATIONS | app | Reminders, session status, blocker-stopped alert, child notice | Runtime (13+) | Optional | Reminders silent; in-app status remains | — | kept |
| SCHEDULE_EXACT_ALARM | app | Task reminders at the chosen minute | Special access | Optional | Inexact alarm fallback | Exact alarm question (not an alarm clock) | kept |
| USE_FULL_SCREEN_INTENT | app | Attention reminders on lock screen | Special access (14+) | Optional | Heads-up notification | **FSI declaration: not alarm/calling** | kept |
| REQUEST_IGNORE_BATTERY_OPTIMIZATIONS | app | Troubleshooting OEM kills | Only from Setup Guide, user-initiated | Optional | No effect on core | Must justify; risk: Play allows only for core needs → consider removal (29) | kept |
| RECEIVE_BOOT_COMPLETED | app, WorkManager | Re-arm reminders/watchdog | none | — | — | — | kept |
| INTERNET, ACCESS_NETWORK_STATE | app, Firebase, WorkManager | Remote Family | none | Family only | — | — | **removed** |
| ACCESS_WIFI_STATE, CHANGE_WIFI_MULTICAST_STATE | app | Nearby LAN discovery (mDNS) | none | Family only | — | — | **removed** |
| BLUETOOTH, BLUETOOTH_ADMIN (≤API 30), BLUETOOTH_CONNECT | app | Nearby Bluetooth | CONNECT runtime (12+), when user picks Bluetooth | Family only | Bluetooth link unavailable | — | **removed** |
| CAMERA | app, zxing | Pairing QR scan | Runtime, when scanning | Optional (manual code) | Manual code | — | **removed** |
| BIND_DEVICE_ADMIN (receiver) | app | Optional uninstall confirmation | Device admin dialog | Optional | — | Policy conflict (08) | **removed** |
| AD_ID, ACCESS_ADSERVICES_AD_ID | libraries | — | — | — | — | Advertising ID: **No** | removed in both |
| QUERY_ALL_PACKAGES | — | not requested; `<queries>` LAUNCHER only | — | — | — | not needed | — |
| BLUETOOTH_SCAN/ADVERTISE, NEARBY_WIFI_DEVICES, location, microphone, contacts, SMS | — | not requested | — | — | — | — | — |

## Merged release manifest audit (from `app/build/intermediates/merged_manifest/*Release`)

**combined:** ACCESS_NETWORK_STATE, ACCESS_WIFI_STATE, BLUETOOTH_CONNECT, CAMERA, CHANGE_WIFI_MULTICAST_STATE, FOREGROUND_SERVICE, FOREGROUND_SERVICE_SPECIAL_USE, INTERNET, PACKAGE_USAGE_STATS, POST_NOTIFICATIONS, RECEIVE_BOOT_COMPLETED, REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, SCHEDULE_EXACT_ALARM, USE_FULL_SCREEN_INTENT, WAKE_LOCK (WorkManager), READ_GSERVICES (Play services), DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION (AndroidX, app-private). `isMonitoringTool`, `AdminReceiver` present.

**personal:** FOREGROUND_SERVICE, FOREGROUND_SERVICE_SPECIAL_USE, PACKAGE_USAGE_STATS, POST_NOTIFICATIONS, RECEIVE_BOOT_COMPLETED, REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, SCHEDULE_EXACT_ALARM, USE_FULL_SCREEN_INTENT, WAKE_LOCK, DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION. No INTERNET. Exported components: MainActivity (launcher), BlockerAccessibilityService (BIND_ACCESSIBILITY_SERVICE), SystemJobService (BIND_JOB_SERVICE), WorkManager DiagnosticsReceiver and ProfileInstallReceiver (DUMP).
