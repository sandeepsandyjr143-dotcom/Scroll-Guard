# MinuteMine battery optimization — 2026-12-04

## Scope and baseline

- Workspace: `C:\Users\prabh\Downloads\MinuteMine-ui`, `feature/mm-ui`, starting HEAD `b9a0a1e`.
- Codex scope: offline task alarms, recovery, and onboarding work. Concurrent commitment/Settings/PIN edits were preserved. Core enforcement, Family transports, Firebase, and UI rendering remain under their assigned owners.
- Device check: `adb devices` showed no attached device. **All battery, CPU, RAM, wake-lock, Doze, Battery Saver, and OEM measurements are BLOCKED.** No drain percentage is claimed.

## Confirmed task optimizations

| Item | Before and confirmed cause | Change | Before / after operation count | Regression evidence | Limit |
|---|---|---|---|---|---|
| Reminder recovery at process startup | `MinuteMineApplication.onCreate()` opened Room and re-registered every pending alarm on **every** process start, including starts from accessibility and background workers. Native PendingIntent alarms survive ordinary process death. | Recovery runs once per process after `MainActivity` or `TasksActivity` becomes visible. Boot, package replacement, clock/timezone change, and exact-alarm grant receivers still recover immediately. | Background process start: one database recovery and up to N alarm registrations → zero. User-visible process start: one recovery remains to handle force-stop/revocation. Energy not measured. | Kotlin compile and 164/164 unit tests passed. | Visible launch still reconciles N pending tasks; this preserves force-stop recovery. |
| Overdue label wakeup | Each delivered task scheduled an additional `RTC_WAKEUP` inexact alarm 15 minutes later solely to change DUE to OVERDUE and repost a notification. | No new overdue alarm is scheduled. Overdue is persisted on an existing visible task read or recovery event. Legacy overdue PendingIntents are canceled during recovery. | Per due task: one extra wakeup alarm → zero extra wakeup alarms. Energy not measured. | Repository test checks no overdue PendingIntent is created; 164/164 unit tests passed. | An unattended task may remain stored as DUE until the next app view/recovery event; UI refreshes it on resume. |
| Hidden Tasks screen Room observation | `TasksActivity` collected the full task table for its entire Activity lifetime, even after the screen stopped. | Collection now uses `repeatOnLifecycle(STARTED)` and stops with the visible screen. | Stopped screen: one active Room flow/row rendering path → zero. Energy not measured. | Kotlin compile and 164/164 unit tests passed. | A fresh Room emission is expected when the screen becomes visible again. |

Files changed for these optimizations: `MinuteMineApplication.kt` (visible-launch recovery), `tasks/TaskAlarmScheduler.kt` and `tasks/TaskRepository.kt` (remove overdue wakeups and cancel legacy alarms), `tasks/TasksActivity.kt` (visible-only Room collection), `tasks/TaskRepositoryTest.kt` (alarm regression), and `docs/agent-coordination/CODEX_TASKS_ONBOARDING_CONTRACT.md` (recovery contract). All three changes are in commit `69cf532`.

Task reminders still use one native one-shot alarm per chosen reminder time, with precise scheduling only when supported and granted. Snooze/edit replace the same task PendingIntent; cancellation removes it. No Tasks service, polling loop, or direct wake lock was found in the task package. Onboarding uses local SharedPreferences and no background worker.

## Cross-module audit findings for owners

| Owner | Observed operation | Trigger / stop | Follow-up |
|---|---|---|---|
| Claude/core | `TimerService` posts a 1-second handler tick **and calls `NotificationManager.notify()` on every tick**, rebuilding the notification countdown. `BlockerAccessibilityService` has tick/settle handlers. | Focus service / accessibility lifecycle. | P0 measurement/fix candidate: native chronometer or phase-change-only notification updates, while preserving timer and enforcement accuracy. Do not change the validated one-second enforcement behavior without device regression. |
| Claude/core | `AccessibilityHealthWorker` schedules unique 15-minute periodic work; `SyncWorker` schedules network-constrained 15-minute Remote Family work; `NearbySyncWorker` schedules 15-minute local sync. | Scheduled by product state; cancellation varies by worker. | Audit necessity, start/stop gates, and Battery Saver behavior with physical traces. Do not silently drop policy delivery. |
| Claude/core | Firestore snapshot listeners and Nearby socket loops exist in Family components. | Family session/connection lifecycle. | Measure listener and transport cost in Remote/Nearby modes; preserve authorization and retry correctness. |
| Antigravity/UI | `MainActivity` has a one-second visible row rebind loop inside `repeatOnLifecycle(STARTED)`; `PinActivity` retry display also updates each second while STARTED. | Visible lifecycle. | Verify screen-off stop and optimize rows only if measured CPU/render cost warrants it. |
| Antigravity/UI | `BlockActivity` contains one-second visible handlers and a Firestore request listener. | Block screen lifecycle. | Confirm listeners/handlers detach on stop and no hidden rendering remains. |
| Claude/UI coordination | The manifest still declares `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, and setup offers a contextual request. | User visits the setup guide. | Review Play eligibility and device evidence before treating exemption as a default requirement. |

No direct `PowerManager.WakeLock` acquisition was found in the task package or the scanned Kotlin sources. Nearby transport code does use a Wi-Fi multicast lock during NSD discovery; its acquire/release timing belongs in the Family transport measurement. Indirect SDK/WorkManager wake locks require device diagnostics.

## Platform limits and test matrix

- Android exact alarms are user-facing and permission-gated; Doze/OEM behavior must be measured on hardware. [Android alarm guidance](https://developer.android.com/develop/background-work/services/alarms).
- Battery Saver and Device Idle can be observed through `PowerManager` and registered broadcasts, but no task reminder may be silently disabled merely because those states are active. [Android PowerManager API](https://developer.android.com/reference/android/os/PowerManager).
- `BroadcastReceiver.goAsync()` is still time-limited; large recovery batches should be measured before adding more work to a receiver. [Android BroadcastReceiver API](https://developer.android.com/reference/android/content/BroadcastReceiver).
- Controlled scenarios A–L from the brief, including eight-hour idle, 24-hour Personal/Family, Doze, Battery Saver, extreme saver, and reminder latency: **BLOCKED — no device attached**.
- Baseline and optimized batterystats/Perfetto traces: **BLOCKED — no device attached**. No battery target has been validated.

## Validation and commits

- Static audit: PASS — task package has no time polling, periodic work, service, Firebase call, transport, or wake lock.
- Compile: PASS — serialized Gradle rebuild compiled the integrated tree.
- Unit suite: PASS — 164 tests across 28 suites, 0 failures.
- Lint: FAIL — 2 `NewApi` errors in concurrently edited `SettingsActivity.kt` lines 70 and 301 (`PackageInfo.longVersionCode` requires API 28; app min API 26). This file is owned by the UI agent and was not edited by Codex. 161 warnings also reported.
- An earlier full test attempt was interrupted by a Gradle daemon stop; a second run had missing incremental test class output. The serialized `--rerun-tasks --max-workers 1` run above regenerated classes and passed the unit suite.
- Physical device: BLOCKED — `adb devices` empty.
- Exact optimization commit: `69cf532` (`perf(tasks): avoid background recovery and overdue wakeups`).
