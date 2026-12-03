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

## Device session 2026-12-02 (Redmi 24069PC21I, HyperOS 3 / Android 16)

| Check | Result |
|---|---|
| Blocks without "Display over other apps" | PASS |
| 1-min limit → cover → block screen | PASS (YouTube, Instagram, Chrome); cover → block screen in about 0.4–0.6 s |
| Block survives app update (startup snapshot) | PASS |
| Block lifts on time and returns to the app | PASS |
| Recents/Home/rapid/switch transitions | 55 transitions (25 + 30), 0 exposures, 0 stale covers, 0 dual blockers |
| Clear all Recents, app NOT locked | **FAIL (OEM)** — HyperOS kills the process and Android keeps the a11y service "crashed" until the user re-enables it. A foreground service does not help. |
| Clear all Recents, app locked in Recents | PASS 10/10 and 5/5 in stress; guidance added (`56d75cb`) |
| Floating window | PASS — covered at 0.5 s; maximize hands over to the block screen with no dual blocker |
| Split screen (after the second app is chosen) | PASS — only the restricted pane covered, the other usable |
| Split-screen picker preview strip | LIMITATION — HyperOS does not expose that window to accessibility; static, non-interactive strip |
| Event delay | notificationTimeout 100 → 0 ms (`9ea5aed`) |
| PiP, parental pairing on device | NOT TESTED |

## Integration

`integration/mm-release` @ `07a92f4` = core hardening + `feature/mm-ui` (`e968d42`).

- Unit tests: 124/124.
- Lint: 0 errors.
- Installed on device: launches, rules preserved, notification icon shown.
## Hybrid architecture batch (2026-12-03)

| Item | Status |
|---|---|
| Crashlytics / Analytics / Messaging removed | PASS (APK dex scan: 0 classes) |
| 7-day family history | PASS (unit + emulator 64/64) |
| One policy engine (`PolicyApplier`) for Firestore + nearby | PASS (unit) |
| Nearby crypto / handshake / idempotent exchange | PASS: 18 unit tests over real TCP loopback (RFC 5869 vector, tamper, replay, reorder, reflection, unauthorised peer, duplicate/stale policy, double decision, unpair) |
| LAN / hotspot transport on device | **BLOCKED** — phone disconnected; PC test client `pc_parent.py` ready |
| Bluetooth transport on device | **BLOCKED** — needs 2 phones |
| Wi-Fi Direct, BLE | NOT IMPLEMENTED |
| Firebase remote regression | Unit tests only; device NOT TESTED this batch |
| Uninstall protection (device owner) | NOT TESTED — needs a dedicated, provisionable test device |
| Nearby UI | Antigravity (contracts §11–13) |
