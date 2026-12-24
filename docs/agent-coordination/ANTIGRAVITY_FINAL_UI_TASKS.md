# Antigravity: final UI tasks (hardening, 2026-12-24)

Written by Claude (core). Core branch: `hardening/final-production-20261224`. Your work: a new branch based on it. Coordination rules are at the end.

The core changes listed here are already implemented and tested on the JVM. Each task below says which core API to use. Do not re-implement policy in the UI. When a task needs a core change, ask for it in `INTEGRATION_STATUS.md`.

## Core changes you should know about

| Area | API | Notes |
|---|---|---|
| Sleep weakening gate | `SleepSettingsGate.save(context, draft)` returns `Saved`, `Invalid`, `Failed` or `NeedsVerification(op)` | The **only** way to save Sleep settings. Never call `SleepPreferencesStore.save` from UI. |
| Ten-question Sleep challenge | `PinActivity.intentFor(ctx, op)` with `CommitmentOperation.ApplySleepSettings` | 10 questions (4 maths, 4 logic, 2 GK). Header string `core_sleep_challenge_header`; progress `commitment_step_format` = "Question %1$d of %2$d". |
| Window identity | `engine/WindowIdentity` | No UI. Covers are now stable on HyperOS. |
| Reliability guide | `DeviceGuideCatalog.reliabilitySteps(family): List<String>` | Plain sentences; the last item is always the "menu names can differ" caveat. |
| Deletion | `LocalDataEraser.erase(ctx, Scope.HISTORY / Scope.ALL)` returns `Result(failedParts)` | Show `core_delete_incomplete` when `!ok`. |
| Task notification ids | `TaskNotifier.notificationId(id)` / `TaskNotifier.cancel(ctx, id)` | Never use `task.id.toInt()` as a notification id. |

## Tasks

1. **Sleep switch dialog.** `SleepModeActivity` already shows an `AlertDialog` (`core_sleep_off_title` / `core_sleep_weaken_title`, body `core_sleep_weaken_body`, buttons Continue / Keep Sleep Mode). Restyle it to the Sleep design system: a bottom sheet with the same strings and the same two outcomes. Keep the behaviour: the switch stays ON while the dialog is open and while the challenge runs.
2. **Challenge screen for ten questions.** Make sure "Question 10 of 10", the segmented progress for 10 and the 60 s timer (`tvQuestionTimer`) fit at 360 dp width and 200% font scale. One question at a time; four options.
3. **Reflection screen after question 10.** The final COMPLETED screen already shows a message and Confirm change / Keep my limit. For Sleep, use the Sleep tone (night palette). The behaviour must not change.
4. **Cover overlay as the Sleep surface.** On HyperOS the full BlockActivity may never appear (background start refused). The overlay drawn by `BlockerAccessibilityService.addOverlay` is then the only surface. Propose a layout that matches the Sleep block (icon, "X is paused", "Unlocks in …", Go home) within an `AccessibilityService` overlay, which supports only plain Views. Send the layout spec; core will wire it.
5. **Reliability guide screen.** Render `reliabilitySteps(DeviceGuideCatalog.detect())` after the Accessibility walkthrough and in Protection health. Each step is a checklist row the user ticks themselves. Never show a step as "done" automatically, because MinuteMine cannot read these settings.
6. **Protection health card.** Add a line for Xiaomi family devices: "If the block screen does not appear, allow pop-up windows while running in the background" (deep link: app details settings).
7. **Task reminder explanation.** In the Tasks reminder-mode picker, explain that while the phone is in use Android shows attention reminders as a banner, and that full screen is used on the lock screen only. On Xiaomi, link to reliability step 5.
8. **Privacy Centre.** The history delete now also clears Insights usage summaries and the Sleep report. Update the confirmation copy to say so, and show `core_delete_incomplete` on partial failure.
9. **Settings › Clear local data.** Same as task 8 for `Scope.ALL`. Keep the existing commitment gate in front of it.
10. **Sleep screen after the challenge.** On return, the screen reloads the saved state (`SleepPreferencesStore.load`). Add a short success or "not changed" message area using the existing Snackbar anchor.
11. **Home and Sleep live state.** Home's Sleep card and the Sleep pill must read `SleepModeController` (live night), not the saved prefs. This was the §7 contract and is still required for Home.
12. **Morning report attempts.** Show `report_attempts` with neutral wording ("You reopened restricted apps 3 times").
13. **Responsive layout (§21).** Test every screen at 320 dp, 360 dp and 411 dp widths, at 100%, 130% and 200% font, in landscape, and with display size Large. No clipped buttons and no text truncated without an ellipsis.
14. **Accessibility (§21).** TalkBack labels for every icon-only control, a minimum touch target of 48 dp, and contrast of at least 4.5:1 for body text. The challenge must be fully operable with TalkBack (FLAG_SECURE does not affect TalkBack).
15. **Remove dead UI.** No Family, pairing or parent strings may remain reachable. Core has already changed the POCO walkthrough step 4 copy to "Ask someone you trust". Check your layouts for any remaining parent wording.
16. **Screenshots for the Play listing.** After tasks 1–14, capture the store screenshots from a debug build with demo data. They must not show private names, chats or feeds.

## Coordination rules (§22)

- Claude does not edit your worktree. You do not edit `engine/`, `sleep/SleepModeController.kt`, `sleep/SleepSettingsGate.kt`, `commitment/`, `data/` or `BlockerAccessibilityService.kt`. Ask for changes instead.
- Shared files (`BlockActivity.kt`, `SleepModeActivity.kt`, `PinActivity.kt`, string files): keep each change small, say in the commit message what you changed, and rebase before you push.
- Never force-push. Never commit device recordings or screenshots that show private content.
