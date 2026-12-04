# MinuteMine Codex feature validation — 2026-12-04

## Baseline

- Authorized workspace: `C:\Users\prabh\Downloads\MinuteMine-ui`, branch `feature/mm-ui`, starting HEAD `dab0ff6`.
- At baseline, `scripts/` was untracked and tracked files were clean. During implementation, another agent edited commitment challenge, settings, motivation, strings, and PIN layout files. Those edits were preserved and excluded from Codex's change set.
- Feature commit: `518ce06` (`feat(tasks): add offline reminders and local onboarding`). Follow-up resume/clear refinement is in the next Codex commit.
- Existing Room schema was 5; existing notifications were timer/health channels. No task reminder engine or exact alarm permission existed.

## Implementation and status

| Area | Status | Evidence / limit |
|---|---|---|
| Three-question onboarding, skip, back, resume, edit, clear | PASS | Local `OnboardingRepository`, configurable question IDs/copy, welcome handoff, functional questionnaire; Robolectric tests |
| Existing-user upgrade and all-skipped path | PASS | Legacy `seen_welcome_v1` maps to completed state; skip-flow test |
| Local task model and migration | PASS | Additive Room 5→6 migration; migration tests preserve prior tables and validate schema |
| Create/edit/delete/cancel/complete/snooze | PASS | `TaskRepository` operations; lifecycle and repository tests; UI actions exposed |
| Reminder scheduling | PASS | `AlarmManager` one-shot exact when granted, inexact otherwise; genuine capability returned |
| Stale callback prevention | PASS | Task ID and revision validated before delivery; repository test |
| Notification actions and attention fallback | PASS | Gentle/default and Attention/high channels, Open, acknowledge, 5-minute snooze; no unsupported full-screen launch |
| Boot/update/time/permission recovery | NOT TESTED | Recovery receiver and startup reconciliation compile; no physical device attached |
| Focus restrictions coexistence | NOT TESTED | Task code does not call focus-engine APIs or mutate rules; on-device coexistence not exercised |
| Swipe acknowledgement | NOT TESTED | `TasksActivity` has a slide control and accessible button calling the tested `acknowledge(id)` operation; no device was available to exercise the gesture |
| Physical-device reminder delivery, battery saving, Airplane Mode | BLOCKED | `adb devices` returned no attached device on 2026-12-04 |

## Validation

- PASS — Isolated `:app:compileDebugKotlin` completed after the initial shared `app/build` file lock; Gradle output was redirected to a temporary directory.
- PASS — Full `:app:testDebugUnitTest` and `:app:lintDebug` completed together in the isolated build directory after the UI and recovery changes (`BUILD SUCCESSFUL`, 2026-12-04).
- PASS — Focused feature tests rerun after the last alarm-delivery fix: 8 tests in 4 suites, 0 failures (`TaskRepositoryTest`, `TaskLifecycleTest`, `TaskMigrationTest`, `OnboardingRepositoryTest`).
- PASS — After the resume/clear refinement, `OnboardingRepositoryTest` and `TaskRepositoryTest` reran successfully (3 tests, 0 failures).
- PASS — `:app:compileDebugKotlin` reran after adding the interim slide interaction.
- PASS — `TaskLifecycleTest` and `TaskRepositoryTest` reran after the task-history correction (5 tests, 0 failures).

## Permissions and Play limits

- Existing: `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`. New: user-granted `SCHEDULE_EXACT_ALARM`; no `USE_EXACT_ALARM` or `USE_FULL_SCREEN_INTENT` added.
- Android says exact-alarm access must be checked with `canScheduleExactAlarms()`, and fresh Android 14 installs may start denied. See [Android alarm guidance](https://developer.android.com/develop/background-work/services/alarms).
- Android 14/Play restrict default full-screen-intent access to qualifying calling and alarm apps. MinuteMine Tasks uses a high-importance notification instead. See [Android 14 behavior changes](https://developer.android.com/about/versions/14/behavior-changes-14) and [Google Play policy](https://support.google.com/googleplay/android-developer/answer/18265346).
- Exact time is a requested scheduling capability, not a guarantee against OEM power management. Approximate delivery is labeled as such.

## Remaining integration work

- Antigravity: replace the interim presentation with final branded onboarding, Tasks, and swipe UI while keeping the repository/acknowledgement contracts.
- Claude/integration owner: review shared Room 6 migration and manifest additions; the existing 5,000-message selector already reads the new local profile/goal keys.
- Device validation: install on hardware and test timed delivery, heads-up behavior, boot recovery, permission revocation, and active focus coexistence. No result is claimed for these scenarios yet.
