# 16 — Battery and foreground service

Covers `BATTERY_PERFORMANCE_REPORT.md`, `FOREGROUND_SERVICE_DECLARATION.md`, `FOREGROUND_SERVICE_VIDEO_SCRIPT.md`.

## Design (code evidence)
- Accessibility service is event-driven (window events). Tick: 1 s only while a restricted/tracked app is in front or a block is pending, otherwise 15 s (`engine/TickPolicy.kt`); stops on screen-off.
- No wake locks held by the app (grep `newWakeLock`: none). WorkManager: accessibility watchdog 15 min (cancels itself when nothing is enforced), SyncWorker 15 min only for Remote families (now reads 2 docs when unchanged).
- Firestore: live listeners only on paired Remote devices; status pushes ≤1/min during restricted-app use.
- Bluetooth: no continuous scanning (no BLUETOOTH_SCAN).
- Persistence: usage flushed every ≤15 s and on transitions.

## Measurements
**NOT MEASURED** in this release cycle. No Battery Historian / `dumpsys batterystats` comparison was run; no claims are made. Plan: `adb shell dumpsys batterystats --reset`, 8 h overnight idle and 1 h screen-on with 3 restricted apps, compare baseline (feature/mm-final) vs RC, report mAh per uid and wakeups.

## Foreground service declaration (Play Console > App content > Foreground services)
- Type: **specialUse**, subtype in manifest: "App usage timer and blocker".
- Text: "TimerService runs only while the user has started a focus session. It keeps the session countdown accurate and shows an ongoing notification with the time left and a stop action. It stops when the session ends or the user stops it. No other foreground service is used; app blocking itself runs in the AccessibilityService."
- Video: start a focus session → show ongoing notification → open a restricted app (blocked) → end session from notification → notification disappears.

## Battery-optimisation exemption
`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` is requested only from the Setup Guide after the user taps it. Play restricts this to apps whose core function is adversely affected; justify or remove (29).
