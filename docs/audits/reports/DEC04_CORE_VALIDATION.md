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
| Protection health (§14) | `EnforcementHealth` exists; no per-state split yet | Source review | Distinct states (rules configured, session active, app blocked) | P1 |
| Permissions (§15–16) | Audited (below) | Manifest grep | Remove `SYSTEM_ALERT_WINDOW` after a device check | P1 |
| Icons (§17) | Not re-audited | — | NOT TESTED | P2 |
| Firebase / hybrid family (§18–30) | Present on branch (Nearby LAN/BT, Remote, Hybrid modes; 7-day history) | Earlier commits `0983aaf`, `ff85ead` | Wi-Fi Direct, BLE, local-only hotspot, E2EE for remote payloads, two-device tests | P1–P2 |
| Commitment challenge + 5,000 messages | Engine done; library in progress | Tests below | Library completion count in §M | P1 |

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

**Missing:**

- An accessible non-arithmetic alternative.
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
| SYSTEM_ALERT_WINDOW | **No runtime consumer found.** Covers are `TYPE_ACCESSIBILITY_OVERLAY`, and BlockActivity is started by the bound accessibility service, which is exempt from background-activity-launch limits. Still requested by `SetupGuideActivity`. | **Recommend removal after one device check** (HyperOS background-start behaviour) |
| INTERNET, ACCESS_NETWORK_STATE | Remote Family (Firebase); nearby LAN | Family only |
| ACCESS_WIFI_STATE, CHANGE_WIFI_MULTICAST_STATE | NSD discovery (Nearby) | Family only |
| BLUETOOTH/ADMIN (≤30), BLUETOOTH_CONNECT | Nearby BT | Family only |
| CAMERA | QR pairing scan | Family only, requested at scan time |
| AD_ID, ADSERVICES_AD_ID | Removed via `tools:node="remove"` | OK |

**Gaps:**

- No `BLUETOOTH_SCAN` or `NEARBY_WIFI_DEVICES`, so Wi-Fi Direct and BLE discovery are not possible as shipped. Those transports are **not implemented**.
- No location, microphone, contacts, SMS or storage permissions. Good.

**Status:** NOT TESTED on device.

### MM-D04-07 · Not addressed this session (honest list)

| Area | Status |
|---|---|
| Protection-health state split (§14) | NOT DONE |
| Icon pipeline re-audit (§17) | NOT TESTED |
| Wi-Fi Direct / BLE / local-only hotspot transports (§19) | NOT IMPLEMENTED |
| E2EE for Firebase family payloads (§22) | NOT IMPLEMENTED. Nearby links are encrypted per `NearbyCrypto`; Firestore payloads are TLS plus encryption at rest only, which is **not E2EE**. |
| Firebase cost model (§30) | NOT DONE |
| Firestore emulator rules tests | NOT RUN this session |
| Two-device family tests | BLOCKED |
| `lintRelease` / `assembleRelease` / `bundleRelease` | See §R |
| Review/merge of UI `dab0ff6` | PENDING |

## §M Message library

- Asset path: `assets/commitment/NN_<category>.tsv`. All entries are hand-written.
- `CommitmentLibraryValidationTest` checks:
  - 10 files, exactly 500 per category, 5,000 in total
  - unique IDs
  - no exact or one-word-swap duplicates
  - length limits
  - no banned, diagnostic or attributed wording
  - all tones present in every category
- Current count: see the latest commit message. The library is committed only when the test passes.

## §R Build and test results

See the latest commit for command outputs. Release signing is not configured, so release artifacts are unsigned and not release-ready.
