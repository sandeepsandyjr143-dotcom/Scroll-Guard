# MinuteMine — Master Hardening Progress

- **Branch:** `feature/mm-hardening`, worktree `ScrollGuard-hardening`
- **Base:** `integration/sg-release` @ `ecf5a5d`
- **Audit reference:** `58ab20f`
- **Status keys:** PASS = verified by tests; DONE = implemented and unit/emulator-tested, device test pending; BLOCKED; NOT TESTED.

| # | Item | Status | Commit |
|---|---|---|---|
| 1 | Recent Apps / floating-window enforcement bypass | DONE; device 100-transition test BLOCKED (phone disconnected) | `ecd42b6` |
| 2 | Stale overlays / dual blockers | DONE (same plan); device test BLOCKED | `ecd42b6` |
| 3 | Usage persistence integrity (ack-after-write, serialized, atomic parental flush, day guard) | PASS (unit + Room) | `556d2a0` |
| 4 | Parent unpair authorization, idempotent deletion, child released on remote unpair | PASS (emulator 64/64) | `f1333b9` |
| 5 | Parental Control back-navigation loop, leaked listeners, double claims | DONE; device NOT TESTED | `ad33e3e` |
| 6 | 1–180 min timers, ±1 steps, typed entry, natural format | PASS (unit); device NOT TESTED | `ac7cd49` |
| 7 | Genuine child-app icons (bounded remote icons + caches) | PASS (emulator rules); device NOT TESTED | `7ba3950` |
| 8 | Confirm-based parental app selection | DONE; device NOT TESTED | `7ba3950` |
| 9 | Child usage reporting (30-day history, report model) | PASS (unit + emulator) | `3af491e` |
| 10 | Startup window, hydration retry, health states, overlay permission optional | PASS (unit) | `4424710` |
| 11 | Extra-time approval double grant | DONE (transaction); emulator rules unchanged | `4c77a39` |
| 12 | Analytics: no default 70 %, measured consistency, deduped blocks | PASS (unit) | `e8736da` |
| 13 | Motivation engine (offline, non-repeating, child-safe) | PASS (unit); 1,000-message library pending from Antigravity | `1eab9ce` |
| 14 | Brand MinuteMine (user-facing) + disclosures match behaviour | DONE | `2b77f7d` |
| 15 | Release builds (lintRelease, assembleRelease, bundleRelease) | PASS (unsigned; keystore is owner-held) | — |
| 16 | Docs, contracts, Play package | DONE | this commit |
