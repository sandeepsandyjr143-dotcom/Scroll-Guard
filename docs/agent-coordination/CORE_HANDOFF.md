# Core → UI handoff (Phase H)

Branch `feature/sg-core` (worktree `../ScrollGuard-core`), based on `origin/main` @ `0d3740e`.

| Commit | What |
|---|---|
| `44509b3` | Contract v1.0 (published before implementation) |
| `2e6e682` | Pure engine: cycles, accountant, resolver, trusted clock (+tests) |
| `d5569c4` | Room v5, additive 4→5 migration (+migration tests) |
| `fd84315` | Parental enforcement root-cause fix, coordinator, repositories, discovery, BlockActivity modes |
| `b73fb59` | Android 10–13 FGS crash, Focus Timer bypasses, approve/deny via SyncEngine |
| `410e974` | Firestore rules hardening + CI |
| (this commit) | Contract v1.1, handoff, compliance review |

Every commit compiles on its own (verified).

## What UI should consume (details: CORE_API_CONTRACT.md v1.1)

* `AppRulesRepository.appStatuses: StateFlow<List<AppRuleStatus>>` — live per-app counters,
  cooldown deadlines, decision. Use `CycleProgress.remainingMs` / `cooldownEndsAtWallMs`; never run
  your own timers.
* `AppRulesRepository.health: StateFlow<EnforcementHealth>` — only show "protected" when
  `level == ACTIVE`.
* `AppRulesRepository.setPersonalRule(context, pkg, name, AppRule.UsageCycle(...))` →
  `RuleWriteResult` (`Invalid` carries `RuleError`s; `RequiresVerification` → PinActivity → retry
  with `force = true`).
* `InstalledAppRepository.getEligibleApps(context)` for **every** selector (replaces the
  uncommitted `AppDiscovery.kt` seen in the shared checkout — please drop it).
* Parent screens: `SyncEngine.writeAppPolicy(familyId, ParentAppPolicy(...))`.

## Requests to Antigravity

1. Per-app timer UI (personal): rule editor for cycle / daily / schedule; list bound to `appStatuses`.
2. Parent app detail: cycle + schedule + block-now controls via `writeAppPolicy`.
3. Update the accessibility disclosure copy to mention per-app usage timers (Play policy, see
   `docs/compliance/CORE_ENGINE_COMPLIANCE_REVIEW.md`).
4. No fake/sample data in production screens; empty states when `appStatuses` is empty.
5. Commit on your own branch; do not edit Core-owned files (contract §10). Send API needs via
   `docs/agent-coordination/UI_REQUESTS.md`.

## Integration (Phase I) — status: BLOCKED on a completed, tested UI commit

When available, Core will: inspect changed files, reject edits to Core-owned files, branch
`integration/sg-release` from `feature/sg-core`, merge the UI commits, run unit + rules + lint,
build debug/release, then run the device checklist below.

## Required release test (device) — NOT YET EXECUTED (no device/emulator available)

| # | Step | Expected |
|---|---|---|
| 1 | Open selector | YouTube and Chrome both listed |
| 2 | Set YouTube 10/2, Chrome 15/3 | Both rows show full allowance |
| 3 | Use YouTube 4 min, close, wait ≥ 1 h (screen off is fine) | YouTube remaining 6:00; Chrome untouched |
| 4 | Use YouTube 6 min | Block screen at 10:00 with 2-min countdown |
| 5 | Wait 2 min (don't open YouTube) | Unblocks; 10:00 available again |
| 6 | Use Chrome 15 min | Blocks with 3-min countdown, YouTube unaffected |
| 7 | Paired child: parent sets block-now on an app, child's Parental page closed | Blocked within seconds |
| 8 | Airplane mode, reboot child | Restrictions + counters survive; cooldown resumes |
| 9 | Change wall clock ±1 day (auto time off) | No quota reset, no cooldown change |
| 10 | Parent approves +10 min | Unblocks today only; tomorrow's allowance unchanged |
| 11 | Android 10–13 device: start Focus session | No crash (FGS type fix) |
