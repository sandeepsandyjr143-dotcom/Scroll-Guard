# Integration status

Integration owner: Core (Claude Code). Nothing has been pushed to any remote.

## Branches

| Branch | Worktree | Head | State |
|---|---|---|---|
| `main` | `ScrollGuard-main` | `0d3740e` (= `origin/main`) | Untouched baseline |
| `feature/sg-core` | `../ScrollGuard-core` | see `git log` (contract v1.1 @ `fd28649`; merge-write fix `79acc31`) | Core complete pending device validation |
| `feature/sg-ui` | `../ScrollGuard-ui` | `8de4346` (merge of core @ `410e974` into UI `4987241`) | Round 2 in progress, uncommitted |
| `integration/sg-release` | `../ScrollGuard-integration` | `90ccf04` | Built; see that branch's copy of this file for Gates 6–7 |

## Gates

| # | Gate | Status | Evidence |
|---|---|---|---|
| 1 | Baseline recorded | PASS | `0d3740e`: 34/34 unit tests (clean detached worktree) |
| 2 | Contract published before UI integration | PASS | v1.0 `44509b3`, v1.1 `fd28649` |
| 3 | Core unit tests | PASS | 86/86 `./gradlew testDebugUnitTest` (an earlier report of 97 was an arithmetic error) |
| 4 | Firestore rules (emulator) | PASS | 55/55 (5 new holes proven failing on old rules first) |
| 5 | Core lint / builds | PASS | lintDebug 0 errors (50 warnings); debug APK; release APK unsigned (no keystore) |
| 6 | UI branch review (below) | **PENDING** — waiting for Antigravity's round-2 commit | |
| 7 | Integration branch: merge, full unit + rules + lint, debug/release build | Not started | |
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
