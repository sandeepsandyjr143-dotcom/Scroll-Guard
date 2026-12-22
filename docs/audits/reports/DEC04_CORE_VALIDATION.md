# DEC04 Core Validation (Claude Code, `feature/mm-hardening`)

Status values:

- **PASS** — actually validated
- **FAIL** — tested and failed
- **BLOCKED** — a dependency or hardware was unavailable
- **NOT TESTED** — no validation was performed

**Device:** `adb devices` returned no attached device for this whole session. Every physical-device item is therefore **BLOCKED**. The recordings (326154/216/217/218/219.mp4) are not in any worktree. Their documented observations were used as reproduction targets. No frame analysis is claimed.

## Phase A — baseline

| Item | Evidence |
|---|---|
| Git state | `feature/mm-hardening` was clean at `0e0e799`, strictly behind `integration/mm-release` (`b98bad0`), and was fast-forwarded. Codex (`07a92f4`) had no commits beyond integration. The UI branch has 1 unmerged commit, `dab0ff6`, which was **not** merged here: it edits `BlockActivity`/manifest and needs review. |
| Baseline tests | 142/142 `testDebugUnitTest` on `b98bad0` (JDK 17 at `~/.jdks`; `JAVA_HOME` is not set in the shell). |

### Requirement status overview

| Requirement | Current implementation | Evidence | Remaining | Pri |
|---|---|---|---|---|
| Enforcement gap (§6–8) | Overlay + BlockActivity, WindowPlanner | Source review, unit tests | Device latency numbers, 100× regression matrix | P0 |
| Rule OFF during session (§9) | Fixed: all personal types removed, sources reported | `PolicySourcesTest` | Device repro | P0 |
| End Session without maths (§10) | `FocusSessionController` confirm-only | `FocusSessionControllerTest` | Antigravity styling | P0 |
| App selection (§11) | Two concepts confirmed; `AppPolicyView` contract | Source review | Unified picker UI (Antigravity) | P1 |
| Every toggle/Save (§12) | Partial: rule editor, picker, End Session | Tests above | Full audit of Settings/Family toggles | P1 |
| Timer/usage (§13) | Existing engine kept; monotonic paths verified earlier | 142 baseline tests | Not re-audited today | P1 |
| Protection health (§14) | Done (`081fd28`): `ProtectionStatusResolver`, parent-restricted packages counted | `ProtectionStatusResolverTest` (7) | Antigravity styling | P1 |
| Permissions (§15–16) | `SYSTEM_ALERT_WINDOW` removed (`5f62722`) | `ManifestPermissionsTest` (Robolectric, merged manifest) | One HyperOS device check of BlockActivity start | P1 |
| Icons (§17) | Not re-audited | — | NOT TESTED | P2 |
| Firebase / hybrid family (§18–30) | Present on branch (Nearby LAN/BT, Remote, Hybrid modes; 7-day history) | Earlier commits `0983aaf`, `ff85ead` | Wi-Fi Direct, BLE, local-only hotspot, E2EE for remote payloads, two-device tests | P1–P2 |
| Commitment challenge + 5,000 messages | One engine (hardening) + one library/selector (mm-ui model), consolidated in `78b7480` | Tests below; mm-ui validator PASS | PinActivity rebind (Antigravity) | P1 |
| Device-owner release (§7) | P0 fixed (`5f62722`): `OwnerReleaseGate` | `OwnerReleaseGateTest` (3) | Settings UI must use credential confirmation (Antigravity) | P0 |
| Firebase init isolation (§8) | Done (`d397721`): no init provider; `FirebaseGate` mode policy | `FirebaseGateTest` (2) | — | P1 |

## Issues

### MM-D04-01 · P0 · One-second enforcement gap (326154)

**Existing implementation**

- Cover overlays (`TYPE_ACCESSIBILITY_OVERLAY`) for every visible restricted window.
- BlockActivity is started for a full-screen restricted app.
- Planning ran on accessibility events (`notificationTimeout=0`) plus a 1 s tick.

**Confirmed root causes (from source)**

1. The plan was recomputed only on an event or on the 1 s tick. When the platform stops emitting `TYPE_WINDOWS_CHANGED` mid-animation (Recents reopen, Home), a cover kept stale bounds for up to 1 s. Stale bounds show up as a compact cover, or as a cover over the wallpaper.
2. The cover was dropped as soon as BlockActivity's window appeared in the window list. That happens **before** its first frame, so the app was exposed between the two surfaces.
3. The cover's first frame waited for an app-icon decode. The first block screen also read the motivation asset on the main thread.

These are application-controlled latencies. Android event-delivery latency is now measured separately and is not claimed to be zero.

**Fix** — commit `697d77b`:

- **Settle burst:** extra passes at 16/50/120/250/500 ms. It re-arms only on a plan change, so it is bounded.
- **Handoff hold:** a restricted window hidden *only* by our own block window keeps its cover until BlockActivity reports its first committed frame. It is never held under the launcher or another app, and has a 1 s safety timeout.
- The icon now decodes after the first frame, and the motivation asset is prewarmed on a background thread.
- No relaunch while the block screen is resumed for the same package.

**Instrumentation**

- `EnforcementTrace` records 8 stages in uptime ms. The ANDROID_EVENT stage comes from `event.eventTime`, which separates platform delay from MinuteMine processing.
- It reports median, P95 and max.
- Debuggable builds log it: `adb logcat -s SG-LAT SG-WIN`.

**Single-surface question**

The overlay and BlockActivity are both kept:

- Only the Activity pauses the restricted app and hosts the interactive controls.
- Only the overlay covers split-screen, freeform and PiP windows.

The handoff hold removes the gap between them. Replacing the Activity entirely is not justified without device evidence.

| Evidence type | Result |
|---|---|
| Automated | PASS. `EnforcementTraceTest` (6) and `WindowPlannerTest` (+4 handoff cases: held under own block screen; dropped after render; never held under the launcher; never held for an unrestricted app). |
| Physical | **BLOCKED** (no device). Required runs: 100× Recents reopen with `SG-LAT` capture, plus the §8 matrix. |

**Remaining limitations**

- Platform event-delivery delay is outside app control.
- OEM Recents implementations may report final rather than animated bounds; only device logs can show which.
- Status: **fix implemented; device validation BLOCKED**.

### MM-D04-02 · P0 · Rule OFF during an active session (326219)

**Confirmed root causes**

1. `AppTimerSettingsDialog` OFF called `removePersonalRule(<type of selected radio>)`. Any other personal rule type, such as a daily allowance behind a cycle, stayed active.
2. Chrome left Managed Apps because it had no rules left, but it was still a **focus-session member**. It stayed blocked by the session, which was correct, and nothing told the user why.

**Fix** — commit `445ceb0`:

- `disablePersonalRules` deletes every PERSONAL rule (DAO `deleteRulesFor`). PARENT rules are never touched.
- `PolicyResolver.activeSources` and `AppPolicyRepository.view` report FOCUS_SESSION, PERSONAL_RULE and PARENT independently.
- The editor tells the user which policy still blocks the app.
- The verification check now uses an explicit PERSONAL_RULE source instead of the top reason.

**Precedence**

- Restrictions are a union: anything blocking means the app is blocked.
- Parent sources apply only while parent controls are active.
- Child-side personal toggles cannot alter parent rules, because the repository writes PERSONAL only.

| Evidence type | Result |
|---|---|
| Automated | PASS. `PolicySourcesTest` (6), including a 32-combination agreement check between `resolve` and `activeSources`. |
| Physical | BLOCKED. |

### MM-D04-03 · P0 · Compulsory maths on End Session

**Existing implementation:** End Session opened `PinActivity`, a 3-digit addition, every time.

**Fix** — `445ceb0`:

- `FocusSessionController.requestEnd` and `end` give a confirm-only flow: End session / Continue focusing, showing the remaining time.
- Ending resets only `TimerState`. Individual rules, session membership and parent policy are preserved.
- The voluntary commitment challenge applies only if the user enabled it.

| Evidence type | Result |
|---|---|
| Automated | PASS. `FocusSessionControllerTest` (8, Robolectric): confirm-only by default; idempotent end; opt-in requires a completed challenge; opt-out blocked mid-session; membership guard. |
| Physical | BLOCKED. |

### MM-D04-04 · P1 · App selection "disappears" (326216/218)

**Confirmed root cause:** not lost data. `AppPickerActivity` writes focus-session membership (`TimerState.monitoredApps`, saved on every toggle). The Apps dashboard lists only per-app rules from Room. Two separate concepts were presented as if they were one.

**Additional confirmed defect:** unticking an app in the picker during a LOCKED session unblocked it immediately, with no friction.

**Fix** — `445ceb0`:

- Membership now goes through `FocusSessionController.setMember`. Removal during a session needs confirmation, or the challenge if the user opted in.
- New `AppPolicyView` contract for Antigravity's unified picker.

| Evidence type | Result |
|---|---|
| Automated | PASS (`FocusSessionControllerTest`). |
| Physical | BLOCKED. The unified picker UI is Antigravity's work. |

### MM-D04-05 · P1 · Voluntary commitment challenge (addendum)

**Implemented** (`445ceb0`):

- Five stages: exactly 2 addition, 2 subtraction and 1 multiplication, across 14 formats.
- One question and one new message per stage. No repeats within a challenge; categories are diversified.
- Recent-history avoidance covers the last 300 messages.
- Optional profile weighting from Codex's onboarding tags.
- Retry delay is 0, 0, 10 … 60 s, capped at 60 s.
- State is persisted with `commit()` and survives rotation and process death. After a reboot, the retry deadline is re-derived, bounded by 60 s.
- Continue Focusing is available at every stage. Natural expiry closes the challenge.
- The authorized operation is claimed exactly once.
- Parent restrictions never use the challenge.

**Evidence:** PASS. `ArithmeticQuestionsTest` (5, including an independent brute-force solver that checks every format has exactly one answer) and `CommitmentChallengeTest` (12).

**Since then (`78b7480`):**

- Accessible non-arithmetic path: `CommitmentChallenge.acknowledge` (10 s reading pause per stage, no arithmetic). Test: `accessiblePathNeedsAReadingPausePerStageAndNoArithmetic`.
- Messages come from the single shared library and selector (see MM-D04-08).

**Missing:**

- The Settings opt-in UI and disclosure (Antigravity).
- APK size measurement (see §M).

**Physical:** BLOCKED.

### MM-D04-06 · P1 · Permissions audit (merged manifest of this branch)

| Permission | Feature / need | Status |
|---|---|---|
| BIND_ACCESSIBILITY_SERVICE (service) | Detection, blocking | Required |
| PACKAGE_USAGE_STATS | Reconcile usage after process death | Optional (DEGRADED without it) |
| POST_NOTIFICATIONS | Session notification, health alert | Optional (API 33+) |
| FOREGROUND_SERVICE(+SPECIAL_USE) | TimerService | Required while a session runs |
| RECEIVE_BOOT_COMPLETED | Restore after reboot | Required |
| REQUEST_IGNORE_BATTERY_OPTIMIZATIONS | OEM background kills | Optional; needs a Play justification |
| SYSTEM_ALERT_WINDOW | **Removed** (`5f62722`): no runtime consumer. Covers are `TYPE_ACCESSIBILITY_OVERLAY`; BlockActivity is started by the bound accessibility service. Setup-guide row, `canDrawOverlays` checks and `EnforcementHealth.overlayPermission` removed. `ManifestPermissionsTest` fails if it returns. | Removed. One device check on HyperOS still owed. |
| SCHEDULE_EXACT_ALARM | Codex Tasks reminders (`518ce06`); user-granted, `canScheduleExactAlarms()` checked, approximate fallback | Tasks only (after merge) |
| INTERNET, ACCESS_NETWORK_STATE | Remote Family (Firebase); nearby LAN | Family only |
| ACCESS_WIFI_STATE, CHANGE_WIFI_MULTICAST_STATE | NSD discovery (Nearby) | Family only |
| BLUETOOTH/ADMIN (≤30), BLUETOOTH_CONNECT | Nearby BT | Family only |
| CAMERA | QR pairing scan | Family only, requested at scan time |
| AD_ID, ADSERVICES_AD_ID | Removed via `tools:node="remove"` | OK |

**Gaps:**

- No `BLUETOOTH_SCAN` or `NEARBY_WIFI_DEVICES`, so Wi-Fi Direct and BLE discovery are not possible as shipped. Those transports are **not implemented**.
- No location, microphone, contacts, SMS or storage permissions. Good.

**Status:** NOT TESTED on device.

### MM-D04-07 · P0 · Device-owner release was authorized by the commitment challenge

**Found in:** the uncommitted `feature/mm-ui` work (mm-ui `SettingsActivity` → `PinActivity` with `RELEASE_DEVICE_OWNER`). Passing the arithmetic challenge led to `clearDeviceOwnerApp()`. On a paired child device, this let the child remove parental protection by doing maths. This violates §7.

**Fix (`5f62722`, hardening):** `protection/OwnerReleaseGate` is now the only authority, and maths is never an input to it.

| Device state | Decision |
|---|---|
| Paired child (remote **or** nearby) | `REFUSED_PAIRED_CHILD`. The parent must unpair first. |
| Personal, secure lock screen | `REQUIRES_DEVICE_CREDENTIAL` until the device PIN, pattern, password or strong biometric is entered within 30 s. This is proven by an auth-bound Keystore key (`UserNotAuthenticatedException`), not by a UI flag. |
| Personal, no secure lock screen | `ALLOWED` after explicit confirmation. Nothing stronger exists locally. |

`UninstallProtection.releaseDeviceOwner()` and `setUninstallBlocked(…, false)` both refuse unless the gate returns `ALLOWED`. Factory reset and Android recovery are untouched.

**Evidence:**

- PASS: `OwnerReleaseGateTest` (3: policy table, a paired child refused even with a credential, refusal wired into `UninstallProtection`).
- BLOCKED: physical Keystore behaviour.

**Gap:**

- There is no parent-initiated *remote* device-owner release command. The path is: unpair, then release locally.
- The Settings entry point must be rebound by Antigravity (see the contracts §8).

### MM-D04-08 · One commitment engine, one library (§1–2 of the coordination brief)

**Engine.** I compared both implementations on the brief's criteria. The **hardening engine** (`commitment/CommitmentChallenge`, `CommitmentRepository`) is authoritative.

| Criterion | hardening | mm-ui (`CommitmentChallengeEngine`) |
|---|---|---|
| Authorizes device-owner release | Never | **Yes (P0, above)** |
| Opt-in; End Session confirm-only | Yes / Yes | Default `ARITHMETIC_FIVE_STEP` |
| Persistence | `commit()`, process death, BOOT_COUNT reboot re-derivation | In-memory UI state |
| Single-shot authorization | `claim` exactly once | Callback |
| Retry delay | 0, 0, 10 … 60 s, bounded across reboot | Not bounded across process death |
| Source-aware (never parent rules) | Yes | No |
| Accessible non-arithmetic path | Yes (`acknowledge`) | No |
| Maths correctness | Brute-force uniqueness test over all 14 formats | Generator test |

**Adopted from mm-ui unchanged:**

- the message model and JSONL loader (`motivation/CommitmentMessage.kt`)
- the Codex-aware selector (`CommitmentMessageSelector` in `MotivationRepository`, which reads `minutemine_onboarding` `profile`/`goals`)
- child-safe tone filtering
- `CommitmentMessageLibraryTest`
- `scripts/validate_commitment_messages.py`

**Not integrated:** `CommitmentChallengeEngine`, `MathQuestionGenerator`, `CommitmentModels`.

**Library.** There is exactly one commitment library asset: `assets/motivation/commitment_messages.jsonl`, with 5,000 lines in 10 categories of 500. The duplicate 5,000-line TSV commitment library and its parser are deleted, and the old TSV test is preserved outside the repo. The separate block-screen seed set `assets/motivation/messages.tsv` (4 KB, from `b98bad0`, read by `MotivationalLibrary`) is not a commitment library and is unchanged.

Semantic audit of the mm-ui asset:

- Categories c01–c08 were template-combinatorial: about 25 headline templates × 20 supports per category, and only about 950 distinct supporting lines across 4,000 messages.
- They were replaced by 4,000 individually written messages (`scripts/commitment_sources/`, reproducible with `scripts/merge_commitment_library.py`).
- c09–c10 are kept from mm-ui and are still template-derived. They are **flagged for replacement** by the library owner. No new generation happened after the coordination brief.

Validator results (mm-ui validator):

- **PASS**
- 0 within-category near-duplicates (Jaccard 0.72)
- max headline 80, max support 192
- no banned patterns

Size: 1,751,519 bytes raw, 264,363 bytes compressed in the debug APK (measured).

### MM-D04-09 · Codex Tasks/onboarding coexistence (§3)

Codex's commits `518ce06`, `28680a7` and `b9a0a1e` (plus Antigravity's `dab0ff6` beneath them) are **not ancestors** of `feature/mm-hardening`. I did not rebuild them.

I merged them on a separate trial branch, `trial/dec04-integration` (worktree `ScrollGuard-trial-integration`), with **no change to the mm-ui worktree**. Two textual conflicts were resolved:

- **Manifest:** keep `SCHEDULE_EXACT_ALARM`; keep `SYSTEM_ALERT_WINDOW` out. Codex's branch carries it only from the shared base.
- **`AppTimerSettingsDialog`:** keep the operation-typed `onLaunchVerification` and add `onParentSave`.

Source review of the coexistence:

- Task code never touches `TimerState`, rules, `BlockActivity` or Family policy. Notification actions only call `TaskRepository.acknowledge` and `snooze`, and are revision-checked.
- There is no full-screen intent, overlay or background activity launch.
- Channels `personal_tasks_gentle` and `personal_tasks_attention` do not collide with `MinuteMine Timer` or `MinuteMine Alerts`.
- Two independent `BOOT_COMPLETED` receivers are fine.
- `recover()` at Application start runs on `Dispatchers.IO` and touches only task tables. It also runs when the accessibility service starts the process, which is harmless.
- Room 5→6 is additive (`MIGRATION_5_6` plus a migration test).
- `OnboardingPreferencesStore` reads Codex's prefs directly. No second selector exists.

A third, non-textual conflict appeared only at compile time: Antigravity's `SettingsActivity` launched `PinActivity` in verify-only mode (removed in `445ceb0`) before releasing device owner. On the trial branch only (`8082211`), that button now uses the contracts §8 flow: `OwnerReleaseGate.prepare`, then the system device-credential prompt. If there is no secure lock screen, it goes straight to the gate. `UninstallProtection.releaseDeviceOwner()` still decides in every case, so there was never a bypass. Antigravity should adopt or replace this when rebinding (contracts §8).

Build and test on the trial merge: see §R (210 tests pass).

**Physical coexistence** (a reminder firing during an active block): BLOCKED.

### MM-D04-10 · Block-screen handoff (`697d77b`) review (§4)

**Preserved.**

**Fixed in `d397721`:** a stale first-frame callback could clear a newer handoff for the same package. `BlockActivity` now echoes `EXTRA_HANDOFF_TOKEN`, and `onBlockScreenRendered(pkg, token)` ignores a mismatched token.

The cover cannot persist indefinitely:

- `HANDOFF_TIMEOUT_MS = 1000` expires in `activeHandoffs()` on every re-plan, and the 1 s tick guarantees a re-plan.
- The worst case is about 2 s if the callback never arrives.
- Package changes, launcher and Recents re-plan through the existing window planner.

The covers are `NOT_FOCUSABLE` `TYPE_ACCESSIBILITY_OVERLAY` windows, sized to each restricted window's visible fragment. By source review, system bars, Back, Home, Recents, the shade and emergency calls lie outside them. Gesture-navigation and emergency-call behaviour on a device: BLOCKED.

**Honesty notes:**

- A frame-commit callback (`registerFrameCommitCallback`, or a double `post` before API 29) shows the frame was *committed*, not *presented*.
- No gap-free claim is made without device screen recordings.
- Split-screen, floating windows and accessibility disconnect: source review only; device BLOCKED.

### MM-D04-11 · Firebase and privacy (§8)

| Item | Finding |
|---|---|
| Init provider | `FirebaseInitProvider` removed (`tools:node="remove"`). `FirebaseGate` initializes lazily. `FirebaseGateTest.applicationStartDoesNotInitializeFirebase` passes. |
| SDKs | BoM 33.2.0: `firebase-auth-ktx` and `firebase-firestore-ktx` only. **No Analytics, Crashlytics or Performance.** The manifest comment mentioning analytics is stale. AD_ID is removed. |
| Mode policy | REMOTE → remote allowed. HYBRID → only with `remoteFallbackAuthorized`. NEARBY_ONLY → never. Enforced in `BlockerAccessibilityService` (sync listener), `BlockActivity` (time request hidden) and `AppIconLoader`. **Fixed:** HYBRID without fallback previously still attached the Firestore listener. |
| Backup | `allowBackup="false"`. No cloud or device-transfer backup of local prefs, Room or the Keystore. |
| Local-only data | Onboarding, Tasks, commitment state, message history and personal rules never leave the device. |
| Cloud metadata (Remote/Hybrid only) | `families/{id}` holds the child device name (`MANUFACTURER MODEL`), `config` (parent rules), `status` (per-**restricted**-package consumed seconds, ≤7 finished days of history, `lastSeen`, `accessibilityHealthy`, last tamper reason), `catalog` (**all launchable apps**: package and label), `icons` (PNG per catalog app) and `requests`. `pairing/{code}` is short-lived. Firebase Auth UIDs and server timestamps apply. |
| Retention | 7 days, enforced by `UsageHistory.RETENTION_DAYS`. `status` is written with `set`, so older days disappear from the cloud. (A code comment saying "≤ 30" is stale.) |
| E2EE | **Not E2EE** for Firestore: TLS in transit plus Google encryption at rest. Google and the project owner can read the payloads. Nearby links use AES-256-GCM, with HKDF keys from the QR secret, so only paired devices can decrypt them. |
| Cost | Status push is change-based plus an hourly heartbeat. Listeners only attach when remote is allowed. No billing changes were made. |

**Privacy limitation to decide (owner):**

- The `catalog` and `icons` upload covers every launchable app, not only restricted ones. The parent picker needs the list. Options: upload only on parent request, or hash-free opt-in.
- No code change was made pending a decision.

### MM-D04-12 · Offline transports (§6)

| Transport | Classification | Automated evidence | Physical |
|---|---|---|---|
| LAN (NSD + TCP) | **Complete** | `NearbySessionTest`, `RoutePlannerTest`, `NearbyCryptoTest` | BLOCKED |
| Hotspot (user-created, both devices on it) | **Partial**: works as LAN; no in-app hotspot setup | as LAN | BLOCKED |
| Local-only hotspot | **None** | — | — |
| Wi-Fi Direct | **None**: enum value and route-order entry only | — | — |
| Bluetooth Classic (RFCOMM) | **Complete** (insecure RFCOMM; app-layer AES-GCM) | Session and crypto tests | BLOCKED |
| BLE | **None**: enum value only | — | — |
| QR pairing | **Complete** | `NearbyCryptoTest` (key derivation) | BLOCKED |
| Remote (Firestore) | **Complete** (not E2EE) | `firestore-tests` (see §R) | BLOCKED |
| Hybrid | **Complete** policy (`FirebaseGate`, route planner) | `FirebaseGateTest`, `RoutePlannerTest` | BLOCKED |

No `BLUETOOTH_SCAN`, `NEARBY_WIFI_DEVICES` or location permissions are declared. They would be needed only if BLE or Wi-Fi Direct were implemented. Recommendation: remove `WIFI_DIRECT` and `BLE` from `AUTO_ORDER` and the UI until they are implemented, so nothing advertises a transport that does not exist (Antigravity owns the UI labels).

### MM-D04-13 · Still open (honest list)

| Area | Status |
|---|---|
| Physical-device validation (latency, handoff recordings, reminders, two-device Family) | BLOCKED: no device attached |
| Wi-Fi Direct, BLE, local-only hotspot | NOT IMPLEMENTED |
| E2EE for Firestore payloads | NOT IMPLEMENTED |
| Parent-remote device-owner release | NOT IMPLEMENTED (unpair-then-release) |
| c09–c10 message categories still template-derived | Flagged; no new generation per the brief |
| Catalog/icons upload scope | Owner decision pending |
| Icon pipeline re-audit (§17) | NOT TESTED |
| Signed release | Not possible: no signing config in the repo (correctly) |

## §M Message library

- One asset: `assets/motivation/commitment_messages.jsonl` (JSONL, schema version 1), 5,000 messages, 10 × 500.
- Validated by `scripts/validate_commitment_messages.py` (mm-ui) and `CommitmentMessageLibraryTest`. See MM-D04-08 for the audit and provenance.

## §R Build and test results

Run on 2026-12-04, JDK 17.0.21, AGP 8.2.2, Gradle 8.4, on `feature/mm-hardening` at `d397721` plus the uncommitted documentation and comment changes in this commit. No code changed after these runs.

| Command | Result |
|---|---|
| `gradlew testDebugUnitTest` | **PASS**: 201 tests in 32 classes, 0 failures, 0 errors, 0 skipped (from `app/build/test-results/testDebugUnitTest/*.xml`). Includes `OwnerReleaseGateTest`, `FirebaseGateTest`, `ManifestPermissionsTest`, `CommitmentChallengeTest` and `CommitmentMessageLibraryTest`. |
| `gradlew lintDebug` | **PASS**: 0 errors, 123 warnings |
| `gradlew lintRelease` | **PASS**: 0 errors, 123 warnings (release lint-vital included) |
| `gradlew assembleDebug` | **PASS**: `app/build/outputs/apk/debug/app-debug.apk`, 13,359,951 bytes, debug-signed |
| `gradlew assembleRelease` | **PASS**: `app/build/outputs/apk/release/app-release-unsigned.apk`, 4,656,618 bytes, **unsigned** |
| `gradlew bundleRelease` | **PASS**: `app/build/outputs/bundle/release/app-release.aab`, 6,653,361 bytes, **unsigned** (no `META-INF` signature) |
| Firestore rules (`firebase-tools@13 emulators:exec --only firestore --project demo-minutemine`, `firestore-tests` mocha) | **PASS**: 64 passing, 0 failing, local emulator only. Nothing deployed. |
| `python scripts/validate_commitment_messages.py` | **PASS**: 5,000 messages, 10 × 500, 0 near-duplicate pairs (Jaccard ≥ 0.72), max headline 80, max support 192 |
| APK assets | `assets/motivation/commitment_messages.jsonl` (1,751,519 bytes) is present in the debug APK, release APK and AAB (`base/assets/…`). The only other motivation asset is the 4 KB block-screen seed `messages.tsv` (see MM-D04-08). |
| Trial merge `trial/dec04-integration` (`a275b2e`): `testDebugUnitTest assembleDebug` | **PASS after one trial-only fix** (`8082211`). The merge alone failed to compile: `SettingsActivity.kt:241` references `PinActivity.EXTRA_VERIFY_ONLY` (added by `dab0ff6`, removed by `445ceb0`). The fix rebinds that button to the contracts §8 credential flow. After it: 210 tests in 36 classes, 0 failures, 0 errors, 0 skipped (including Codex's `TaskRepositoryTest`, `TaskLifecycleTest`, `TaskMigrationTest`, `RoomMigrationTest`, `OnboardingRepositoryTest` and `ManifestPermissionsTest`). assembleDebug produced a 13,018,030-byte APK containing `commitment_messages.jsonl`. The merged manifest has `SCHEDULE_EXACT_ALARM`, but not `SYSTEM_ALERT_WINDOW` or `FirebaseInitProvider`. The trial branch builds in `local.properties` and `google-services.json` copied from hardening; both are gitignored and not committed. |

**Not release-ready.** No signing configuration is in the repository, correctly, so the release APK and AAB are unsigned. They cannot be installed or uploaded as they are. Nothing was published.

**Environment notes:**
- One earlier Gradle run was stopped by an external `gradle --stop` from another agent sharing the Gradle home. It was re-run, and the results above come from the completed re-run.
- The first emulator attempt failed before any test ran, because Java was not on the `PATH` seen by firebase-tools. It was re-run with Java on the `PATH`.
