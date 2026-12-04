# Codex onboarding and Tasks contract — 2026-12-04

This implementation is on `feature/mm-ui`. Shared-file edits are limited to the Room registration/migration, manifest declarations, welcome handoff, application recovery, and one Tasks navigation item. The concurrent commitment challenge and message-library files were preserved.

## Onboarding UI contract

- `OnboardingQuestions.all` supplies stable step and option IDs plus editable copy. `OnboardingRepository(context).read()` supplies persisted step, selections, skips, completion, and Personal/Family choice.
- `beginQuestions()`, `continueFrom(step)`, `skip(step)`, `back()`, `editQuestions()`, and `clearAnswers()` are the UI operations. Skipping all questions still completes onboarding and unlocks the full app.
- `WelcomeActivity` passes Personal/Family selection to `PersonalizationActivity`, which currently renders a functional local questionnaire. Antigravity can restyle or replace this view and retain the repository API.
- Onboarding is local SharedPreferences. No account, identity provider, network lookup, or measured screen-time claim is used.
- `OnboardingPreferencesStore` in the existing commitment message code reads the `profile` and `goals` keys from this same preferences file. Its mapping to message tags is already present. Do not add a second message selector.

## Tasks UI contract

- `TaskRepository(context)` is the only task operation boundary. Use `create(TaskInput)`, `edit(id, TaskInput)`, `snooze(id, minutes)`, `acknowledge(id)`, `complete(id)`, `cancel(id)`, `delete(id)`, `clearHistory()`, `get(id)`, `all()`, and `observeAll()`.
- `TaskSaveResult.Saved` contains the persisted task ID, actual next reminder time, and `SchedulingCapability`. `Rejected` contains a reason and relevant capability. Display precise and approximate scheduling distinctly.
- `TaskHistory.filter` provides Today, Upcoming, In Progress, Overdue, Snoozed, Completed, and All. `TasksActivity` is a working interim surface; Antigravity may replace its views and keep the operations.
- Swipe acknowledgement must call `acknowledge(id)`; also expose an equivalent accessible button. `TasksActivity` has a working slide control and button. This changes DUE/OVERDUE to IN_PROGRESS, never COMPLETED. The notification action already calls the same operation.
- Custom snooze accepts integer minutes `1..1440`; presets are 5, 10, 15, 30, and 60. Successful snooze returns the actual next time and preserves the original scheduled time.
- Trust-based completion calls `complete(id)` and requires no evidence. Task operations do not alter `TimerState`, app rules, or Family policies.
- Task rows remain in local Room until explicit deletion/history clearing or app removal. No seven-day personal-task purge and no cloud task backup exist.

## Reminder and permission contract

- `TaskAlarmScheduler.capability(mode)` returns PRECISE, APPROXIMATE, NOTIFICATIONS_DISABLED, or ALARMS_UNAVAILABLE. The app declares user-granted `SCHEDULE_EXACT_ALARM`, not `USE_EXACT_ALARM`.
- `TaskPermissionContract.notificationSettings(context)` and `exactAlarmSettings(context)` supply contextual settings intents. Request access after the user chooses a timed reminder. Saving an approximate reminder is allowed with clear delivery wording.
- Gentle notifications use a default-importance channel. Attention reminders use a high-importance channel and may show a heads-up alert when Android and the user allow it. Neither mode uses full-screen intent, AccessibilityService, overlays, or background Activity launch.
- Alarms use task ID PendingIntent identity and schedule revisions to reject stale callbacks. Recovery responds to boot, package replacement, time/timezone changes, exact-alarm grant, and the first visible Main/Tasks launch in a process. Background process startup does not reopen Room solely for task recovery.
- DUE-to-OVERDUE classification occurs when Tasks becomes visible or another recovery event occurs. It does not schedule a second wakeup alarm merely to change a status label.
- Android may delay even a precise alarm under device power policies. A denied notification permission or disabled channel rejects new reminder scheduling. Permission revocation after creation can suppress notification delivery; the app reconciles on next process start.

## Shared integration points

- Room schema moves from 5 to 6 through additive `MIGRATION_5_6`; generated schema is committed under `app/schemas/`.
- Manifest adds only task-related receivers/activities and `SCHEDULE_EXACT_ALARM`; the existing `POST_NOTIFICATIONS` and `RECEIVE_BOOT_COMPLETED` declarations are reused.
- Antigravity owns the final visual Tasks and onboarding presentation, including the swipe control. Claude owns the focus engine and message library. Keep their concurrent changes intact.
