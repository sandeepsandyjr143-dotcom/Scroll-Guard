# Integration status

Integration owner: Core (Claude Code). Nothing has been pushed to any remote.

## Branches

| Branch | Worktree | Head | State |
|---|---|---|---|
| `main` | `ScrollGuard-main` | `0d3740e` (= `origin/main`) | Untouched baseline |
| `feature/sg-core` | `../ScrollGuard-core` | see `git log` (contract v1.1 @ `fd28649`) | Core complete pending device validation |
| `feature/sg-ui` | `../ScrollGuard-ui` | `8de4346` (merge of core @ `410e974` into UI `4987241`) | Round 2 left uncommitted (idle); snapshot taken into integration |
| `integration/sg-release` | `../ScrollGuard-integration` | see `git log` | Gates 6–7 pass; device test pending |

## Gates

| # | Gate | Status | Evidence |
|---|---|---|---|
| 1 | Baseline recorded | PASS | `0d3740e`: 34/34 unit tests (clean detached worktree) |
| 2 | Contract published before UI integration | PASS | v1.0 `44509b3`, v1.1 `fd28649` |
| 3 | Core unit tests | PASS | 86/86 `./gradlew testDebugUnitTest` (an earlier report said 97 — arithmetic error; every suite passed) |
| 4 | Firestore rules (emulator) | PASS | 55/55 (5 new holes proven failing on old rules first) |
| 5 | Core lint / builds | PASS | lintDebug 0 errors (50 warnings); debug APK; release APK unsigned (no keystore) |
| 6 | UI branch review (below) | PASS after integration fixes | Round 2 snapshot `8e49f2d` + fixes (see below) |
| 7 | Integration branch: merge, full unit + rules + lint, debug/release build | PASS | 86/86 unit, rules 55/55 (unchanged), lint 0 errors, debug APK, release APK (unsigned) |
| 8 | Device release test (CORE_HANDOFF.md, 11 steps) | Not started — no device/emulator | |

## Gate 6 checklist (review of `feature/sg-ui`)

Pass requires every item:

1. Committed (clean worktree); no merge of unreviewed third-party work.
2. No edits to Core-owned files (contract §10): `engine/**`, `rules/**`, `apps/**`, `data/**`,
   services/receivers, `ParentalControlState`, `parental/*` except via documented hunks,
   `BlockActivity.kt`, manifest, Gradle, workflows, `firestore.rules`, `app/schemas/**`.
3. `AppDiscovery.kt` and its tests deleted; every selector uses `InstalledAppRepository`.
4. Personal rule dialog: offers only `UsageCycle`, `DailyAllowance`, `Schedule` and calls
   `AppRulesRepository.setPersonalRule`; handles `Invalid` and `RequiresVerification`
   (→ PinActivity → `force = true`). **No personal "Always blocked"** (`ImmediateBlock` is
   PARENT-only; the engine ignores it and the validator rejects it).
5. Parent app screen writes via `SyncEngine.writeAppPolicy`; TIME approve/deny keep using
   `approveTimeRequest` / `denyTimeRequest` (core hunk in `ParentalControlActivity` preserved).
6. Live data only: rows bound to `AppRulesRepository.appStatuses` / `health`; no hardcoded sample
   values, no local countdown timers; copy is audience-correct (personal dialog must not say
   "your child").
7. `activity_block.xml` keeps view IDs `tvTimer`, `progressTimer`, `tvMessage`, `tvSubMessage`,
   `btnEmergencyPass`, `btnRequestTime`, `tvOverrideStatus`.
8. `strings.xml`: no edits/removals of `core_*` keys; no duplicate names.
9. `UI_HANDOFF.md` cites SHAs that exist on the branch and test counts from the merged tree.
10. Core re-runs on the UI head: unit tests, lint, `assembleDebug` — all pass.

## Findings on `4987241` (round 1) — for round 2 to resolve

| # | Severity | Finding |
|---|---|---|
| F1 | Blocking | `AppDiscovery.kt` + `AppDiscoveryAndPickerTest` duplicate `InstalledAppRepository` (round 2 deleting — uncommitted) |
| F2 | Blocking | Timer dialog offers personal "Always blocked" (parent-only per contract §3.1) |
| F3 | Blocking | `dialog_app_timer_settings.xml` is not inflated by any Kotlin — UI not wired to engine data |
| F4 | Major | Dialog copy says "Your child can use…" though it also serves personal rules |
| F5 | Minor | `UI_HANDOFF.md` cites `faee393` (not on branch) and a pre-merge 37/37 test count |
| OK | — | No Core-owned file edits; required block view IDs present; no `core_*` collisions; dry-run `git merge-tree feature/sg-core feature/sg-ui` is conflict-free |

## Integration log (user directive "do all", 2026-11-30)

Antigravity's round 2 sat uncommitted and idle (~20 min) in `../ScrollGuard-ui`. With the user's
authorisation it was snapshotted verbatim into `integration/sg-release` (`8e49f2d`, attributed);
`feature/sg-ui` and its worktree were not modified. Round-1 findings: F1 fixed by Antigravity
(AppDiscovery deleted, selectors use InstalledAppRepository); F2 fixed (personal mode hides
"Always blocked"); F4 fixed (personal copy). Fixes Core made on top:

| # | Fix |
|---|---|
| I1 | F3: dialog/adapter were never used. Wired MainActivity (live `appStatuses` list, empty/loading state, add-rule app chooser, row edit, health subtitle) and parent app rows → dialog in PARENT mode pre-filled from Firestore. |
| I2 | Moved UI classes out of Core-owned `rules/` into `com.scrollguard.ui.rules`. |
| I3 | `PinActivity` verify-only mode — verifying a rule change used to also END the Focus session. |
| I4 | Countdown froze in cooldown (DiffUtil skipped unchanged rows); 1-s rebind while visible. |
| I5 | Disclosure copy claimed data "never leaves the device"/"100% on-device" — false for a paired child (usage time + app list go to the parent). Corrected; a false privacy claim would violate Play policy. |
| I6 | Core bug: `SyncEngine.writeAppRestriction` used a replacing `set()`; every parent +/- tap wiped cycle/schedule/blockNow/bonus. Now a merge write. |
| F5 | `UI_HANDOFF.md` still cites `faee393` and a pre-merge test count — left for Antigravity (its file). |
