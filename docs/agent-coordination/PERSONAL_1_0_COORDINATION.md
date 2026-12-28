# MinuteMine Personal 1.0: coordination and backend contracts

Updated 2026-12-28 by Claude (backend). Applies to `hardening/final-production-20261224`.

## 1. Where things stand

| Item | Value |
|---|---|
| Backend branch | `hardening/final-production-20261224` (Claude worktree `MinuteMine-p0`) |
| Last audited commit before this brief | `278201c` |
| Backup | branch `backup/pre-rc-20261228` and tag `minutemine-pre-rc-20261228` (both at `278201c`, pushed), plus an offline bundle in the owner's Downloads/MinuteMine_Backups folder |
| Antigravity UI branch | `feature/mm-ui-personal-v2`, worktree `MinuteMine-ui`. Its last commit `08e6ca7` is merged (`0d9efc8`). |
| Antigravity work not yet committed (seen 2026-12-28, untouched by Claude) | Manifest, SettingsActivity, SleepModeActivity, `activity_pin.xml`, `activity_settings.xml`, `sheet_sleep_end_confirm.xml`, `strings_sleep_personal.xml`, new `ReliabilityGuideActivity` + layout, `docs/ui/GOOGLE_PLAY_DATA_SAFETY.md` |
| Branches that still carry the old Family code | `main` (`f036959`), `release/minutemine-personal` and `release/mm-rc1` (`5cef25c`). Never merge them back. |

## 2. Who owns which files

**Backend (Claude).** Antigravity edits these only through a written request in this folder.
- `commitment/*`, `engine/*`, `sleep/*` except `ui/sleep`, `rules/*`, `session/*`, `data/*`, `protection/*`, `notify/*`, `motivation/*` repositories
- In `tasks/*`: `TaskAttention`, `ReminderReadiness`, `TaskNotifier`, `TaskRepository`, `TaskDao`, `TaskAlarmScheduler`, `TaskLifecycle`, the receivers, and the logic in `TaskReminderActivity`
- `BlockerAccessibilityService`, `AndroidManifest.xml` permissions, `build.gradle*`, `.github/workflows/*`
- `res/values/strings_*_core.xml`

**UI (Antigravity).**
- Layouts, drawables, themes, `res/values/strings.xml` copy, `strings_*_personal.xml`
- `ui/*` view code, onboarding screens, `ReliabilityGuideActivity`

**Shared** (both agents edit; the backend rules below are the contract):
- `SleepModeActivity`, `PinActivity`, `SettingsActivity`, `TasksActivity`, `MainActivity`

## 3. Contracts the UI must keep

1. **Commitment gate.** Every weakening change is a `CommitmentOperation`. It launches only through `PinActivity.intentFor(context, op)`. It is applied only by `CommitmentRepository`, never by UI code.
   - Sleep settings: save only through `SleepSettingsGate.save()`. Never call `SleepPreferencesStore.save` from the UI.
   - Execution is journaled: claimed, then applied. `MainActivity` calls `executePendingIfAny` on start; keep that call.
2. **Sleep challenge.** Ten questions (4/4/2) for Sleep operations, and for TurnOffVerification while Sleep is on. Five (2/2/1) everywhere else. Header string: "Question %1$d of %2$d".
3. **Challenge window.** `PinActivity` sets FLAG_SECURE before `super.onCreate`. Do not open dialogs from PinActivity: a dialog is a separate window and would not be secure.
4. **Task reminders.** The UI may read the following; the meaning is fixed:
   - `TaskAttention.readiness(context)` → `ReminderReadiness`:
     - `reach`: BLOCKING_CONFIRMED / BLOCKING_UNCONFIRMED / BLOCKING_BLOCKED_BY_SYSTEM / FULL_SCREEN / HEADS_UP / NONE.
     - `missing`: the ordered `ReadinessStep`s still open.
     - `nextStep`.
   - `TaskAttention.recoveryIntent(context, step)` opens the Android screen that fixes a step. It returns null when Android has none.
   - `TaskAttention.resurfaceEnabled` / `setResurfaceEnabled`: the user's switch for "bring a left reminder back". Default on. There is no Settings row for it yet (UI task).
   - Never present BLOCKING_UNCONFIRMED as "working". It means the permissions are granted, but MinuteMine has not yet seen a background reminder open.
5. **Reminder screen behaviour** (`TaskReminderActivity`):
   - Back is ignored while the reminder is due. Home, Recents, the notification shade, calls and Settings always work.
   - When the user leaves a due reminder, it comes back after 5, 15, 30, 60 and 120 s, then stops. It never comes back during a call or over the dialer, Settings, permission, emergency or system UI.
   - A second due reminder waits behind the first and opens next.
   - The screen follows the live Room row.
6. **Strings.** Backend strings live in `strings_tasks_core.xml` and `strings_sleep_core.xml`. Antigravity may reword them in place but must keep the names and format arguments.

## 4. Open UI tasks for Antigravity (from this brief)

- U1: a Settings → Tasks row for "Bring reminders back" (`setResurfaceEnabled`).
- U2: a Tasks header chip showing `readiness.reach`, which opens the readiness walk (`TasksActivity.showReminderSetupStep` logic).
- U3: a better presentation of the "N more reminders waiting" line on the reminder screen. Today it is appended to `tvReminderScheduledFor`.
- U4: protection-state screens (P8). See `PROTECTION_HEALTH` in `docs/audits/PERSONAL_1_0_AUDIT.md`.

## 5. How work is integrated

1. Antigravity commits on `feature/mm-ui-personal-v2` and says which commit is ready.
2. Claude merges that commit with `git merge --no-ff <sha>` into the backend branch. Conflicts in shared files are resolved by hand, keeping the backend contracts above. Never force-push.
3. The full gate runs: `clean testDebugUnitTest testReleaseUnitTest lintDebug lintRelease assembleDebug assembleRelease bundleRelease`.
4. Push. The RC branch `release/minutemine-personal-1.0` is cut only from a commit that passed the gate.
