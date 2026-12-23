# Sleep Mode & Personal Edition UI ↔ Core Contract

- **UI Branch:** `feature/mm-ui-sleep` (base `5cef25c`)
- **Core Branch (active, uncommitted at time of handoff):** `feature/minutemine-personal-sleep` in `MinuteMine-p0`

## Authoritative Integration Points (for Claude Code)

### 1. Sleep Mode Schedule & Preferences
- UI reads/writes `SleepScheduleConfig` via `com.scrollguard.ui.sleep.SleepPreferencesStore` (local prefs `minutemine_sleep_ui_prefs`).
- Fields: `enabled`, `bedtimeMinutes` (0–1439), `wakeMinutes` (0–1439), `activeDays` (ISO 1..7), `freeTimeAllowanceMin` (0–60), `bedtimeReminderMinBefore` (`0, 5, 10, 15, 30`), `morningProtectionMin` (`0, 5, 15, 30, 45, 60`), `extraAllowedPackages`.
- No competing enforcement timer, alarm, or `AccessibilityService` logic was added by UI.

### 2. Sleep Mode Active Blocker & Exhausted State (`BlockActivity`)
Launch `BlockActivity` with:
- `EXTRA_BLOCK_MODE = BlockActivity.BLOCK_MODE_SLEEP` (`"SLEEP_MODE"`)
- `EXTRA_BLOCKED_PACKAGE` (String)
- `EXTRA_SLEEP_FREE_ALLOWANCE_MIN` (Int)
- `EXTRA_SLEEP_FREE_REMAINING_MIN` (Int; `<= 0` automatically renders the darker **Free Time Exhausted** layout and removes the Use Free Time button)
- `EXTRA_SLEEP_ENDS_AT_MIN` (Int, minutes of day)
- `EXTRA_UNBLOCK_AT_WALL_MS` (Long, used for real `HH:MM:SS` remaining duration on the exhausted screen)
- When the user taps **Use free time**, `BlockActivity` sends an explicit package-scoped broadcast `BlockActivity.ACTION_USE_SLEEP_FREE_TIME` (`com.scrollguard.action.USE_SLEEP_FREE_TIME`) with `EXTRA_BLOCKED_PACKAGE`. The UI never deducts free time locally.

### 3. Morning Report (`SleepMorningReportActivity`)
Honest empty-state contract: writes to `minutemine_sleep_ui_prefs` keys `report_status` (`RECORDED | NO_DATA | ZERO_ALLOWANCE | PARTIAL_COVERAGE | EARLY_EXIT | SCHEDULE_DISABLED`), `report_allowance_min`, `report_used_min`, `report_bed_min`, `report_wake_min`, `report_ts`. Absent `report_status`, UI never fabricates sleep hours or `0%` achievements.

### 4. One More Minute Progressive Penalty
- Per-app UI prefs written by `AppTimerSettingsDialog`: `minutemine_one_more_minute_prefs` (`enabled_<pkg>`, `vib_<pkg>`).
- Pass `BlockActivity.EXTRA_PENALTY_ADDED_SECONDS` (`> 0`) ONLY after backend confirms the penalty. `BlockActivity` animates the `One More Minute · +M:SS` badge (300ms) and triggers a single confirmed haptic.

### 5. Personal Promise (`PersonalPromiseStore`)
- Local-only prefs `minutemine_personal_promise_local`, key `promise_text` (max 240 chars). Never transmitted and never placed in lock-screen notifications.
