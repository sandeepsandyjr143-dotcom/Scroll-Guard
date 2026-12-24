# Final blocking engine audit (2026-12-24)

## Pipeline: one path, unchanged in shape

```
AccessibilityEvent / 1 s tick / screen broadcast   (all on the main looper, serialized)
  → checkAndBlockCurrentApp()
      → EnforcementCoordinator.onObservation  (accounting: ForegroundAccountant → AppCycleEngine, Sleep wallet)
      → snapshotWindows()  ── WindowIdentity.resolve (NEW)
      → observeReopenings() → ReopenDetector → onGenuineAttempt (One More Minute / Sleep attempts)
      → WindowPlanner.plan(windows, decide = PolicyResolver via EnforcementCoordinator.decide)
      → applyCovers(plan.covers)     opaque TYPE_ACCESSIBILITY_OVERLAY per visible fragment
      → triggerBlock(plan.fullScreen) BlockActivity, with backoff (NEW)
```

## Changes in this branch

| Change | File | Why |
|---|---|---|
| Window id → package identity (root reads + `TYPE_WINDOW_STATE_CHANGED.windowId`, pruned every pass) | `engine/WindowIdentity.kt`, `BlockerAccessibilityService.snapshotWindows` | D1/D5/D7: a null root on HyperOS removed the cover (`FINAL_DEVICE_BUG_ANALYSIS.md`) |
| The fallback path (no readable window list) keeps a full-screen cover for a restricted active app | `BlockerAccessibilityService.checkAndBlockCurrentApp` | It used to call `applyCovers(emptyList())` |
| Block-screen launch backoff 0.5 → 1 → 2 → 4 → 8 s while unrendered; reset on first frame | `triggerBlock`, `onBlockScreenRendered` | HyperOS can refuse background starts; stops per-pass `startActivity` churn |
| Every HOME package exempt; Sleep restricts launchable apps only | `InstalledAppRepository`, `SleepModeController.isEssential`, manifest `<queries>` | D6 |

## Invariants (all preserved)

- No hidden APIs, no root, no shell, no gesture injection, no `performGlobalAction`. "Go home" is a plain HOME intent.
- The overlay is `TYPE_ACCESSIBILITY_OVERLAY`, `FLAG_NOT_FOCUSABLE`, opaque and touch-consuming. It needs no `SYSTEM_ALERT_WINDOW`.
- The launcher, System UI, Settings, permission controller, dialer, emergency, telecom, SMS default, clock and this app are never blocked.
- Covers are rebuilt from the live window list every pass and keyed by window id. A cover cannot outlive its window. Identities of departed windows are forgotten in the same pass.
- A held handoff cover only applies when the window is hidden by MinuteMine's own block screen. It is bounded to 1 s.

## Latency

`EnforcementTrace` records 8 stages per episode, and `SG-LAT` logs median, P95 and max every 10 episodes on debuggable builds. **No device numbers exist for this branch**: no device was connected. Measuring them is a device task in `FINAL_REGRESSION_TEST_RESULTS.md`. No figures are invented here.

## Known limits

- If Android delivers neither a readable root nor a state-change event for a window, that window cannot be identified. Nothing in the public API can do better.
- A full-screen BlockActivity on HyperOS needs the user's "Display pop-up windows while running in the background" permission. Without it the cover overlay is the only surface, and it is a complete blocker with message, countdown and Go home.
