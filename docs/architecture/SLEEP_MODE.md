# Smart Sleep Mode — engine

Code:
- `engine/sleep/SleepSchedule.kt`: pure logic, unit-tested in `SleepScheduleTest`.
- `sleep/SleepModeController.kt`: Android state.
- Wiring in `EnforcementCoordinator` and `BlockerAccessibilityService`.

## Windows
- A night belongs to the day it **starts** on. Its id is `"<start date>@<start minute>"` and stays the same for the whole night, however often it is recomputed.
- Start and end are local wall-clock times resolved in the current zone. On a spring-forward night, 23:00→07:00 is 7 real hours; on a fall-back night it is 9. Both cases are tested.
- Phases:
  - `SLEEP`: from start until wake-up.
  - `MORNING`: from wake-up until wake-up plus morning protection (0–60 minutes). Only apps with personal rules are restricted.
  - `OFF`: any other time.

## Night state (`SleepNight`)
- When a night starts, it captures its end time, morning end, allowance and allowed apps. It is persisted to `mm_sleep_core` with `commit()` on every change.
- The night is reconciled on every tick against a trusted wall clock (`TrustedClock`), so changing the clock by hand cannot end it.
- A running night is never replaced. A new night starts only after the stored one is over.
- Edits during a night follow the rules in `PERSONAL_UI_CONTRACT.md` §2: tighten-only when commitment is on, applied at once when it is off.

## Policy precedence
- `PolicyResolver` takes the union of all sources: focus session, personal rule, and Sleep.
- `BlockReason` precedence (the lowest ordinal is the reason reported):
  1. `PERSONAL_SCHEDULE`
  2. `PERSONAL_DAILY_LIMIT`
  3. `PERSONAL_CYCLE_COOLDOWN`
  4. `FOCUS_TIMER`
  5. `MORNING_PROTECTION`
  6. `SLEEP_MODE`
- The unblock time is the latest of all active blocks.
- Sleep free time removes only the Sleep candidate, so it never overrides another restriction.

## Battery
- Sleep needs no alarms or extra services. It is evaluated inside the existing accessibility pass.
- The fast 1-second tick runs only while a night or morning phase is active, or a night starts within 16 seconds (`TickPolicy.tracked`).

## Not yet done
- Bedtime reminder alarm.
- Night history beyond the last report.
- Device validation on HyperOS.
