# MinuteMine Personal Edition: master status

This is the persistent progress tracker (master brief §38). Status words used below:
- **Done**: implemented and unit-tested.
- **Device pending**: needs the physical phone.
- **Owner**: an owner decision or action.
- **Open**: not done yet.

The branch is `feature/minutemine-personal-sleep`. It includes Antigravity's `feature/mm-ui-sleep` (c55a211).

| § | Area | Status | Where |
|---|---|---|---|
| 2 | Family backup (branch, tag, bundle, restore guide) | Done; bundle re-verified 2026-12-23 | FAMILY_BACKUP_AND_RESTORE.md |
| 3 | Parental Control, Firebase, Nearby and Device Admin removed; v6→v7 migration; one-time cleanup | Done | commit 609dd66, PersonalEditionMigrationTest, LegacyFamilyCleanupTest |
| 4 | 5-tab nav (Home / Apps / Sleep / Tasks / Insights) | UI by Antigravity, merged | menu_bottom_nav.xml |
| 5–8 | Sleep Mode engine: DST-safe windows, stable night IDs, essential apps, shared wallet, tighten-only edits under commitment | Done | architecture/SLEEP_MODE.md, FREE_TIME_WALLET.md |
| 9 | Bedtime reminder (one alarm, re-planned on change, boot or time change; once per night) | Done; device pending | notify/BedtimeReminder.kt |
| 10 | Morning protection (rule apps only, 0–60 min) | Done | SleepPolicy |
| 11 | Morning report (measured values, attempts, partial / early-exit states) | Done (core); UI by Antigravity | SleepModeController.writeReport |
| 12–14 | One More Minute: penalty, cap, arming, ReopenDetector, haptics, "+M:SS" | Done; 100-reopen device test pending | architecture/ONE_MORE_MINUTE.md |
| 15–17 | Messages: 5,000-message library validated (10×500, unique). +140 new originals (reopen 60, Sleep 50, morning 30) | Partly done. The 7,000 target is **not** met: 5,140 exist. | PersonalMessagesTest |
| 18 | Future Me promise (local only) | UI by Antigravity, merged | PersonalPromiseStore |
| 19 | Challenge: 2 math + 2 logic + 1 general knowledge, retry table, FLAG_SECURE, visible 60 s per-question deadline (arithmetic mode) | Done | PinActivity, ArithmeticQuestionsTest |
| 20 | Weakening bypasses: rule OFF+Save, deselect, clear data, Sleep off mid-night, verification off mid-night, One More Minute off mid-cooldown | Done | CommitmentRuleGateTest, OneMoreMinuteEngineTest |
| 21 | Raising a limit unblocks immediately; one policy path | Done | POLICY_PRECEDENCE.md |
| 22 | Usage cycles (10 on / 5 off, repeating) | Done (existing tests) | AppCycleEngineTest |
| 23 | Latency instrumentation (8 stages, median / P95 / max) | Instrumented; device pending for numbers | EnforcementTrace |
| 24–25 | Task reminder opens its own screen; one bounded double vibration; sound and vibration switches; stops on any action | Done; device pending | TaskNotifier |
| 26 | Battery: no new services, workers or alarms except one bedtime alarm per night; fast tick only during Sleep or tracked apps | Done (design); device measurement pending | audits/BATTERY_PERFORMANCE.md |
| 27 | HyperOS reliability | Limitation documented; device pending | PLAY_STORE_SUBMISSION §8 |
| 28–31 | Onboarding, app picker, insights, Privacy Centre, responsive UI | UI by Antigravity | — |
| 32 | Permission audit | Done (manifest test); release-artifact `aapt` check owner / device pending | PLAY_STORE_SUBMISSION §2 |
| 33 | Automated tests | See audits/REGRESSION_RESULTS.md | — |
| 34 | Physical device validation | **Device pending**: phone not connected on 2026-12-23 | OWNER_ACTIONS_REQUIRED.md |
| 35 | Play preparation | Drafts written; submission is the owner's | PLAY_STORE_SUBMISSION.md |
| — | Notification cleanup and policy | Done | architecture/NOTIFICATIONS.md |

## Open items
1. **Messages:** about 1,860 more original messages are needed to reach the requested 7,000. The breakdown is reopen 440, Sleep 450, morning 220, tasks 250, Future Me 500. They must be written to the same quality and validated by PersonalMessagesTest. The Sleep blocker also needs a message slot (UI request in PERSONAL_UI_CONTRACT §7).
2. **Device validation** (all items in §34).
3. **UI follow-ups for Antigravity:** PERSONAL_UI_CONTRACT §7.

## Verdict
**Not production-ready.** Compiling and passing unit tests are not enough. Physical-device validation and the owner's Play Console actions are still outstanding.
