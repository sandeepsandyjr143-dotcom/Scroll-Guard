# DEC22 Final Validation — MinuteMine

Branch: `feature/mm-core-dec22` (worktree `ScrollGuard-main/MinuteMine-core`).
Date: 2026-12-22. Verdict: **release candidate, not production-ready.** Physical-device validation is still outstanding (no device was connected).

## 1. Starting point and integration

| Line | Head | Status |
|---|---|---|
| `integration/dec04-final` (core hardening, unpushed) | `b5d4793` | base of this branch |
| `feature/mm-ui` (Antigravity, published) | `c8e4f56` | merged in `3f54d2f` |
| `feature/mm-hardening` (docs) | `0c2e704` | merged in `a4d0334` |
| `main` / `integration/mm-release` (remote) | `58ab20f` / `5515d85` | ancestors of the above |

Evidence that both agents' work is in this branch: `git merge-base --is-ancestor c8e4f56 HEAD` and `… b5d4793 HEAD` are both true.

Resolution rules for the merge:
- All Antigravity presentation work was kept: BlockActivity, EdgeToEdge, the Tasks UI, the reminder screen, the swipe view, personalization, layouts and strings.
- Kept the single commitment engine. Antigravity's duplicate `CommitmentChallengeEngine`, `MathQuestionGenerator` and `CommitmentModels` were removed.
- Kept the source-tracked library: 5,000 unique messages in 10 categories. Categories c01–c08 come from `scripts/commitment_sources`.
  - Antigravity's templated regeneration of the same IDs was dropped, together with its generator (`scripts/msg_bank`).
- Device-owner release stays on the device credential. Maths is never parental authentication.

Not integrated:
- **Antigravity:** the uncommitted change in the `MinuteMine-ui` worktree deletes `beginQuestions`, `editQuestions` and `clearAnswers`. `PersonalizationActivity` and `OnboardingRepositoryTest` still call them, so committing that change would break the build.
- **Integration worktree:** `MinuteMine-integration` holds an uncommitted change in `BlockerAccessibilityService.kt` that removes nearby hosting. It looks like a rollback and was left untouched.

The shield-hourglass logo and the new UI design were not in any published or local commit at validation time. The branch carries the latest UI commit, `c8e4f56`. A UI commit made after this one has to be merged on top of this branch.

## 2. Confirmed bugs, root causes and fixes

| # | Bug (owner report / audit) | Root cause | Fix (commit) |
|---|---|---|---|
| 3 | Choose Apps in setup did not configure apps | Setup's picker only toggled `TimerState.monitoredApps` (global Focus list). Rules were created only by Home's sheet. | `applySelection` is the single selection contract: one Room transaction, existing limits kept, parent rules untouched. The picker now has a draft multi-select, one Continue button and a limits dialog (1–180 min, typed entry), then goes Home. The setup check now means "has rules". (`dca5e56`) |
| 2 | Gentle/Nuclear and the global Focus mode | Legacy product model | The choice is hidden. The legacy Focus list is migrated once into independent per-app cycles. Nothing is deleted. (`dca5e56`) |
| 4 | Rule switch / type change / Save | Switching type left the old personal rule active. A double tap wrote twice. | `replacePersonalRule` is atomic (one personal rule per app). Changing the type of a rule that is blocking counts as loosening. Save is disabled while in flight. (`b3e09d7`) |
| 7 | Scheduled task, no alarm | DUE was recorded and the result of `post()` was ignored. `notify()` on disabled notifications is a silent no-op. The reminder screen showed success without persistence. Custom snooze was not offered anywhere. | New `DELIVERY_FAILED` state on the alarm and recovery paths. Channel and app enablement are checked before notifying. Acknowledge → IN_PROGRESS only, after persistence. A shared presets + custom `SnoozePicker`. (`7929763`) |
| 8A | PolicyApplier races | The gate, config, restriction and rule writes were separate transactions with no serialization. | One Room transaction under a mutex. Applied is returned only after commit. Counters are preserved. Duplicate and Stale are handled. The new test fails 2/2 on the old code. (`22dceed`) |
| 8B | Partial parent writes | The app doc and the `configVersion` bump were two round trips. | WriteBatch for every parent policy write. (`22dceed`) |
| 8C | SyncWorker reported false success | The `pushStatus` and `pushCatalog` results were ignored. | Per-operation results. `SyncHealth` is persisted. Bounded exponential retry (4). (`22dceed`) |
| 8D | Parent picker partial saves | Each app was written sequentially. | One batch. The draft is kept on failure. (`22dceed`) |
| 8E | No genuine icons for nearby parents | The disk cache was read only when Firebase was allowed. | Disk cache first; only the network fetch is gated. (`90e2288`) |
| 8F/10 | Hybrid "internet fallback" | A nearby family has no linked Firestore family, so the Remote route never existed. | The option is disabled with an explanation. An unreachable sync says nothing went over the internet. (`90e2288`) |
| 11 | Orphaned docs after unpair | A child write landing between the subcollection sweep and the family delete orphaned documents. | Parent-only `deletingAt` marker. `childWritable()` in rules. Unpair sets it (best effort). Not deployed. (`159dda8`) |
| 12 | Battery: 1 s tick with the screen off | The fallback tick ran unconditionally. | The tick stops on SCREEN_OFF (accounting is flushed) and resumes on SCREEN_ON/USER_PRESENT. Cooldowns are deadline-based. (`90e2288`) |
| 13 | `longVersionCode` on API 26–27 | Unguarded call in Antigravity's Settings | `PackageInfoCompat` kept in the merge. Lint NewApi: 0. |

Verified at source level, with no change needed:
- **Enforcement path:** synchronous decisions on the main looper from in-memory state. Overlays attach in the same pass. Monotonic trace stages are instrumented. `notificationTimeout=0`.
- **Message library:** 5,000 unique headlines and messages in 10 categories; tests pass.
- **Seven-day Family history:** limited to parent-restricted packages.
- **Permissions:** the manifest is curated; there is no `SYSTEM_ALERT_WINDOW` and AD_ID is removed.

## 3. Test results

| Check | Result |
|---|---|
| `testDebugUnitTest` | **PASS**: 222/222. Includes Room migration and the new selection, task-delivery and policy-atomicity tests. |
| `lintDebug`, `lintRelease` | **PASS**: 0 errors, 202 warnings (67 HardcodedText and 62 UnusedResources, mostly UI layouts). |
| `assembleDebug`, `assembleRelease`, `bundleRelease` | **PASS**. The release outputs are unsigned because no keystore is configured. |
| Firestore rules (emulator 1.19.8, local only) | **PASS**: 65/65 (64 existing + 1 new). Nothing deployed. |
| Physical device: blocking latency, 100× Recents, split-screen, PiP, reboot, Doze, HyperOS | **BLOCKED**: `adb devices` was empty. |
| Two-device Family: LAN, hotspot, Bluetooth, Remote | **BLOCKED**: no devices. |
| Battery (batterystats, 8 h idle, 24 h usage) | **BLOCKED**: no device, so no numbers are claimed. |
| Wi-Fi Direct and BLE transports | **NOT TESTED**. They are not implemented and are not offered in the UI. |

## 4. Remaining limitations and blockers

1. **Physical-device validation of P0 blocking.** Exposure in Recents and split-screen, and the hand-off from compact cover to full-screen, need hardware traces. The code is instrumented (`EnforcementTrace`), but no latency figure exists yet.
2. **Parent dashboard gaps.** The parent sees usage, limit and remaining time. Per-app cooldown remaining and cycle state are not uploaded yet, which needs a status schema extension.
3. **Hybrid Family** needs a reviewed design that links a nearby pairing to a Remote family before it can be offered.
4. **No end-to-end encryption.** Family data in Firestore is protected by rules, not encrypted end to end. Do not describe it as E2EE.
5. **Pending owner approval:** deploying the `firestore.rules` change, and release signing.
6. **ParentalControlActivity crash investigation** needs Logcat from the owner's device. No crash was reproduced.
7. **Full-screen reminders** are not used. Reminders are high-importance heads-up notifications. Google Play restricts `USE_FULL_SCREEN_INTENT` to calling and alarm apps.

## 5. Artifacts

All under `app/build/outputs/` in the worktree:
- Debug APK: `apk/debug/app-debug.apk`
- Release APK, unsigned: `apk/release/app-release-unsigned.apk`
- AAB, unsigned: `bundle/release/app-release.aab`

Core ↔ UI contract: `docs/agent-coordination/DEC22_CORE_CONTRACT.md`.

## 6. GitHub

- Branch: https://github.com/sandeepsandyjr143-dotcom/Scroll-Guard/tree/feature/mm-core-dec22
- Validated commit: https://github.com/sandeepsandyjr143-dotcom/Scroll-Guard/commit/edc3e82d0a2a97965f0843ee9b6754ddafdfac98. All results above are from this tree; the only later commit adds this section.
- Not merged into `main`, not published to Play, and Firebase rules not deployed. Each of these needs separate owner approval.
