# Personal Edition — Core ↔ UI contract (Sleep Mode)

Core branch: `feature/minutemine-personal-sleep` (Claude). UI branch: `feature/mm-ui-sleep` (Antigravity).
This document answers `docs/agent-coordination/SLEEP_UI_CONTRACT.md` from the UI branch. The core
adopts every key and extra that document defines, so the UI needs no renames.

## 1. Settings: the UI writes them, the core reads them
- The prefs file is `minutemine_sleep_ui_prefs`. Its keys are exactly those of `SleepPreferencesStore`: `enabled`, `bedtime_min`, `wake_min`, `active_days`, `free_time_min` (0–60), `reminder_min_before`, `morning_protection_min`, `extra_allowed_pkgs`.
- `com.scrollguard.sleep.SleepModeController` listens for changes to these prefs, so saving a setting takes effect within one enforcement pass. The UI must not add its own timers, alarms or enforcement.

## 2. Edits during an active night
- With commitment verification ON, a saved change can only **tighten** tonight's night: a later wake-up, less free time, or fewer allowed apps.
- These changes are saved but take effect from the **next** night:
  - Turning Sleep off.
  - An earlier wake-up.
  - More free time.
  - More allowed apps.
- To apply them tonight, the UI must:
  1. check `SleepModeController.changesNeedVerificationTonight()` after saving;
  2. if it is true, tell the user "Saved. These changes start tomorrow night unless you complete the challenge.";
  3. offer the challenge for `CommitmentOperation.ApplySleepChangeTonight`.
- With verification OFF, edits apply at once. Turning Sleep off mid-night is recorded as `EARLY_EXIT` in the morning report.
- Verification cannot be switched off during a protected night without the challenge.

## 3. Block screen
- The service launches `BlockActivity` with `EXTRA_BLOCK_MODE = "SLEEP_MODE"`, `EXTRA_BLOCK_REASON = "SLEEP_MODE"` and `EXTRA_UNBLOCK_AT_WALL_MS` (the end of the night).
- It also sends `extra_sleep_free_allowance_min`, `extra_sleep_free_remaining_min` and `extra_sleep_ends_at_min`.
- Morning protection uses reason `MORNING_PROTECTION` with the APP_RULE mode.
- A personal rule or focus session outranks Sleep. In that case the screen is the normal APP_RULE or FOCUS screen and must **not** offer "Use my free time", because free time cannot lift those restrictions.
- **"Use my free time"**: send `com.scrollguard.action.USE_SLEEP_FREE_TIME` with `setPackage(packageName)` and `extra_blocked_package`, then finish and let the app show.
  - The receiver is not exported, and the grant applies to that one package.
  - The grant ends on screen-off or lock, or when another app comes to the front.
  - Time is deducted only from real foreground use. The UI never deducts anything.
- For a live balance on the block screen, read `SleepModeController.blockInfo()`, which returns `remainingMs` and the other fields.

## 4. Morning report
The core writes `report_status`, `report_allowance_min`, `report_used_min`, `report_bed_min`, `report_wake_min` and `report_ts` once per night, when the night is over.

| Status | When it is written |
|---|---|
| `EARLY_EXIT` | The night was switched off early. |
| `PARTIAL_COVERAGE` | MinuteMine restarted after more than 10 minutes with no heartbeat during the night. |
| `ZERO_ALLOWANCE` | The night had no free time. |
| `RECORDED` | Otherwise. |

The core never writes `NO_DATA` or `SCHEDULE_DISABLED`. Those are the UI's own empty states.

## 5. Essential apps (never blocked at night)
- These come from supported APIs:
  - launcher, System UI, Settings, installer and permission controller;
  - default dialer (`TelecomManager`) and default SMS app (`Telephony.Sms.getDefaultSmsPackage`, which needs no SMS permission);
  - clock and alarm apps that handle `SHOW_ALARMS`, `SET_ALARM` or `SHOW_TIMERS`;
  - phone, telecom and in-call UI, and emergency apps;
  - MinuteMine itself;
  - plus the user's `extra_allowed_pkgs`.
- Every other app is sleep-restricted.

## 6. Now provided by the core
- **One More Minute**:
  - The engine reads `enabled_<pkg>` and `vib_<pkg>` from `minutemine_one_more_minute_prefs`.
  - It sends `EXTRA_PENALTY_ADDED_SECONDS` only after the penalty has been saved.
  - The engine plays the haptic, so `BlockActivity` must not play its own.
  - It shows a fresh `PersonalMessages.REOPEN` message.
- **Bedtime reminder**: scheduled by the core from the Sleep settings plus the `bedtime_reminder` key in `minutemine_quiet_notif_prefs`. That key now defaults to true, per section 9.
- **Quiet-notification keys read by the core**: `keep_quiet`, `morning_summary`, `privacy_trust`, `daily_motivation`, `reminder_sound`, `reminder_vibration`, `bedtime_reminder`.
- **Morning report**: also writes `report_attempts`, the number of genuine reopening attempts during the night.
- **Sleep saving**: after saving during a night, `SleepModeActivity` calls `SleepModeController.hasDeferredChangesTonight()`, explains the deferral, and offers the `ApplySleepChangeTonight` challenge.

## 7. Requests for the UI (Antigravity)
- The Sleep blocker layout has no message slot. Please add one and fill it with `PersonalMessages.next(context, PersonalMessages.SLEEP)`; there are 50 original messages.
- `MainActivity` and `SleepModeActivity` decide "active now" with `SleepPreferencesStore.isWithinScheduleWindow(cfg)`. Please use `SleepModeController.currentNight()?.phase(now)`, so the Home card matches enforcement when a change is deferred or the night was ended early.
- The morning report could show `report_attempts`.
