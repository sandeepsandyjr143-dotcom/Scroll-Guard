# Final notification audit (2026-12-24)

| Notification | Channel / importance | ID | Policy |
|---|---|---|---|
| Focus session (foreground service) | `scrollguard_channel` LOW, `setOnlyAlertOnce` | 1 | Re-posted only when phase, health or end time actually change (no per-second updates; the chronometer counts) |
| Protection lost | `scrollguard_alerts` HIGH | 2 | **Fixed:** posted once per outage (skipped if already showing; `setOnlyAlertOnce`). Respects DND (no bypass) |
| Optional info | `mm_info` | 7601 | NotificationPolicy: 1/day by default, max 2, 8 h spacing, quiet 21:00–08:00, none during Sleep |
| Bedtime reminder | `mm_bedtime` | 7602 | Once per night, user-controlled |
| Task reminders | `personal_tasks_gentle` / `personal_tasks_attention` | **Fixed:** `1_000_000 + taskId` | Previously `task.id`: task #1 replaced or cancelled the FGS notification and #2 the protection alert |
| Family notice (legacy) | `family_managed` (deleted) | 7401 | Removed by LegacyFamilyCleanup |

## Task reminders (§11–§12)

- **Standard:** a default-importance notification.
- **Attention:** high importance, plus a full-screen intent **only** when `canUseFullScreenIntent()` is true. Otherwise a heads-up. There is never a background launch or an Accessibility workaround, and the lock screen is never bypassed (no `requestDismissKeyguard`). The reminder screen uses `showWhenLocked` only through the system full-screen-intent path.
- **Play policy (verified 2026-12-24, source.android.com FSI limits page):** on Android 14+, Play revokes `USE_FULL_SCREEN_INTENT` at install for apps without calling or alarm functionality. MinuteMine is neither, so Play installs will normally use the heads-up path. This is an owner decision (see `FINAL_OWNER_ACTIONS_REQUIRED.md`).
- **Actions:**
  - Start now: acknowledged and moved to IN_PROGRESS, not completed.
  - Snooze: the reminder is cancelled and rescheduled once (the revision is bumped).
  - Complete: idempotent (revision and alarm cancel). From a notification launch it calls `finishAndRemoveTask()`, which returns to the previous app.
  - The swipe control has an accessible activation, and the Completed button is the tap alternative.

## Removed or obsolete

`family_managed` is deleted at upgrade. No other obsolete channels were found in the current code. The device channel list must still be checked with `adb shell dumpsys notification` (NOT TESTED).
