# MinuteMine — Master Hardening Report

- **Date:** 2026-12-02
- **Working branch:** `feature/mm-hardening`, worktree `ScrollGuard-hardening`
- **Starting commit:** `ecf5a5d`, `integration/sg-release`, which already contains `58ab20f` and the auth fixes `d06e72b`/`ecf5a5d`
- **Push status:** nothing pushed, merged, deployed or published

This report covers the hardening pass. Architecture already documented elsewhere is referenced rather than repeated:

- `docs/agent-coordination/CORE_API_CONTRACT.md`
- `docs/compliance/*`
- `docs/product/*`

The new interfaces for the UI layer are in `docs/agent-coordination/HARDENING_CONTRACTS.md`.

---

## 1. Confirmed defects and fixes

### P0 — Recent Apps / floating-window enforcement bypass (`ecd42b6`)

**Root causes, confirmed in source:**

1. **Floating windows weren't treated as separate windows.** The old check counted something as a split screen only when two windows didn't overlap. A floating (freeform) window overlaps the full-screen app behind it, so the service decided "single window" and checked only `rootInActiveWindow`. Once focus moved to the launcher, a floating YouTube was never covered.
2. **Recents re-entry relied only on starting `BlockActivity`.** Android delays background activity starts for a few seconds after Home or Recents. Restricted content stayed usable for the observed ~4 s.
3. **Overlays were keyed by bounds and depended on the OEM window list.** A window HyperOS kept listing after it was hidden, or a Recents card with odd bounds, kept a black overlay over the launcher, Instagram and Recents.
4. **The full-screen block screen and a pane overlay could both be up.** There was no single plan deciding which presentation owned a window.

**Fix: `engine/WindowPlanner.kt`.** This is pure code with 11 tests. It makes one authoritative plan per accessibility pass:

- **Visibility** comes from exact rectangle subtraction over `TYPE_APPLICATION` windows in z-order. Windows behind the launcher, Recents or the block screen are never covered.
- **Decisions** are made once per package per pass and consumed by every presentation, including the overlay countdown and reason.
- **Immediate cover.** Every visible restricted window is covered in the same pass by a focus-less `TYPE_ACCESSIBILITY_OVERLAY`. That includes split screen, PiP, freeform windows and Recents re-entry. No activity start is involved, so the launch delay no longer exposes content.
- **Visible fragments only.** An unrelated floating app above the restricted one stays usable.
- **`BlockActivity` only when needed.** It is requested only when a restricted app is the top full-screen window. Once it covers the app, the overlay is dropped on the next pass, so the two blockers never coexist.
- **Overlays are keyed by window ID.** Each pass reconciles them from the live window list: they're removed when the window disappears and moved in place when it moves. All passes run on the main looper, so no delayed callback can recreate a removed overlay.
- **Compact layout for small windows**, which fixes the text wrapping.
- **"Unlocks in mm:ss" wording.** It replaces "Available again in", which read as "available" while a restriction was active.
- **Debug builds only:** an `SG-WIN` log line on every plan change, for device testing.

Not changed, by design: Recents and the navigation controls are never disabled, and no extra permission is used.

### P0 — Accounting and persistence integrity (`556d2a0`)

These audit findings were reverified and all reproduced in code:

| Finding | Fix |
|---|---|
| Counters were marked clean before the Room write ran, so a failed write was never retried unless new usage arrived | The engine keeps a modification `version`. `markCleanIf(version)` clears dirty only for the exact snapshot Room confirmed. |
| Concurrent persists could write an older snapshot after a newer one | All coordinator writes go through one mutex. Snapshots at or below the last written version are skipped. |
| Parental per-package increments weren't atomic; a partial failure re-queued everything, causing double counts | `ParentalDao.incrementConsumedAll` runs as one `@Transaction`. On failure, nothing was applied and everything is re-queued once. |
| A late flush could add yesterday's seconds after the rollover | Pending seconds carry their epoch day, and the SQL `WHERE consumedEpochDay = :day` enforces it. The day reset runs on the same serialized queue. |
| The reconciliation checkpoint advanced even when the write failed | The checkpoint advances only when counters are durable. After process death, usage events re-derive the missing window instead of losing it. |

**Tests:** `PersistenceAckTest` and `ParentalFlushTest` (Room in-memory).

### P0 — Firebase unpair, deletion and orphaned data (`f1333b9`)

- **Confirmed:** the rules allowed only the child to write, and therefore delete, `status/current` and `catalog/current`.
  - Parent-side `unpair()` hit `PERMISSION_DENIED` partway through and aborted.
  - The family document, config and requests were left orphaned.
  - Parent account deletion reported failure, or left data behind if it continued.
- **Rules:** the parent gets **delete-only** access on those two documents. Writes stay child-only.
- **`unpair()`:**
  - Succeeds if the family is already gone, so it's idempotent.
  - Attempts every subdocument and batches collection deletes.
  - Deletes the family document **last**, and only after everything under it is gone. Rules authorize subcollection deletes through the family document.
- **Child release:** a child device is released when the server confirms `config/current` is gone. That document is only ever deleted by unpair. Previously the child enforced a stale policy forever.
- **Account deletion** (from the earlier auth pass, `d06e72b`):
  - Removes every family the parent owns.
  - Aborts before deleting the identity if cleanup fails.
  - Never reports success early.
- **Emulator tests:** +5 positive and adversarial tests.

### P0/P1 — Parental Control loops and leaks (`ad33e3e`)

- **Back navigation.** System Back closed Parental Control from any sub-screen. Up on the pairing screen of a parent with no child looped Hub → no children → pairing, forever. Now `navigateBack()` handles both, one screen at a time.
- **Leaked dashboard listeners.** The four dashboard listeners stayed attached after leaving the dashboard, re-reading the apps collection on every child status push. `hideAllViews()` now detaches them.
- **Late callbacks.** One-shot Firestore callbacks are ignored after the activity is destroyed.
- **Double claims.** The claim button is disabled while a claim is in flight.
- **Earlier auth pass** (`d06e72b`, `ecf5a5d`):
  - "Sign Out" was wired to account deletion;
  - Google accounts couldn't delete;
  - an anonymous session counted as a parent login;
  - the parent role wasn't persisted;
  - the Google account picker never let you switch accounts;
  - the child code was blank on reopen;
  - opening the screen jumped straight to the child pairing code.

### Flexible 1–180 minute timers (`ac7cd49`)

- **Editing:** ±1 minute, accelerating press-and-hold, typed entry with validation, and natural formatting (7m, 1h 13m).
- **Scope:** the personal and parent per-app editors.
- **Limits:** engine and Firestore limits are unchanged (24 h). The editor ceiling is max(180, saved value), so no saved rule is truncated.
- **Unchanged:** global Focus Session settings.

### App selection and genuine icons (`7ba3950`)

- **Parental picker:**
  - selection is kept across search, scrolling and recreation;
  - a selected count is shown;
  - Save writes only the diff;
  - Back with unsaved changes asks before discarding;
  - a failed load of existing rules closes the screen instead of showing everything unchecked, which a later save could have wiped.
- **Icon codec:** `IconCodec` makes 48 px PNGs, capped at 8 KiB encoded and 128 px decoded.
- **Icon storage:** the child uploads changed fingerprints only, one document per app under `icons/{pkg}`.
- **Icon loading:** `AppIconLoader` checks, in order:
  1. memory cache;
  2. the local PackageManager icon (no network);
  3. a 7-day disk cache;
  4. Firestore;
  5. the monogram.
- **Cleanup:** caches and remote icons are removed on sign-out, unpair and deletion.

### Child usage reporting (`3af491e`)

- **On the child:** a 30-day per-app daily history in SharedPreferences (no Room migration). It is updated on each status push and archived at the rollover before reset.
- **In the status document:** a `history` field, bounded to 31 days by the rules.
- **For the parent:** `ChildUsageReport` provides:
  - today, limit (including today's bonus), remaining and status;
  - last sync and staleness;
  - Yesterday / 7 / 30-day totals with their **real** coverage.

### Startup and protection health (`4424710`)

- **Startup window.** `decide()` allowed every per-app-restricted app until Room hydration finished. Block candidates are now persisted on change (`StartupBlockSnapshot`) and enforced until hydration. Expired entries are dropped, so a stale snapshot never extends a block.
- **Hydration failure.** It used to silently lift all per-app restrictions (empty rules). It now retries with bounded backoff and reports `RECOVERY_REQUIRED` after 5 attempts.
- **Health states:** `INITIALIZING` and `RECOVERY_REQUIRED` were added.
- **Overlay permission:** "Display over other apps" no longer gates anything. The manifest entry stays until on-device confirmation.

### Remaining fixes

- **Extra-time approval (`4c77a39`)** grants exactly once: one transaction checks `PENDING`, writes the bonus, bumps the config version and sets `APPROVED`. The bonus is dated with the child's day.
- **Analytics (`e8736da`):**
  - the score is measured consistency, not a 70 % default;
  - block events are de-duplicated within 2 min;
  - locked time is documented as Focus lock time, not "time saved".
- **Motivation engine (`1eab9ce`):**
  - offline, with a non-repeating shuffle bag;
  - the message stays stable within one block event;
  - child-safe filter, tone and category filters, an off switch, and a fallback.
- **Brand (`2b77f7d`):**
  - MinuteMine on every user-facing surface;
  - technical identifiers unchanged;
  - accessibility and privacy disclosures now state icon and history sharing.
- **Status push cost:**
  - identical payloads are sent only as an hourly heartbeat, instead of every 15 min;
  - change detection is a payload fingerprint.

## 2. Already fixed before this pass

The following were verified against current code and skipped:

- the Room singleton race;
- the split-screen black flash;
- return-to-app after a cooldown;
- the Family Hub list rule;
- the parent bind tied to the pairing code;
- policy validation in the rules.

## 3. Test results (actual)

| Suite | Result |
|---|---|
| `testDebugUnitTest` | **124 passed, 0 failed** (87 before this pass) |
| `lintDebug` | 0 errors |
| `lintRelease` | 0 errors |
| `assembleDebug` | PASS |
| `assembleRelease` | PASS — unsigned (no keystore in the repo) |
| `bundleRelease` | PASS — unsigned AAB |
| Firestore emulator rules (`firestore-tests`, cached emulator v1.19.8) | **64 passed, 0 failed** (59 before) |
| Room migration tests | NOT TESTED — no schema change in this pass |
| Instrumentation tests | NOT TESTED — no device or emulator |
| Physical device (100 transitions, split screen / PiP / floating / Recents, pairing, deletion, offline) | **BLOCKED — the phone was disconnected for the whole session.** The procedure is in §5. |

**New test classes:**

- `WindowPlannerTest`
- `PersistenceAckTest`
- `ParentalFlushTest`
- `MinuteDurationTest`
- `ChildUsageReportTest`
- `UsageHistoryTest`
- `StartupBlockSnapshotTest`
- `AnalyticsCalculatorTest`
- `MotivationTest`
- emulator blocks: `[hardening P0]`, `[hardening] icons`, `[hardening] status history`

No tests were disabled or weakened. One new test had a wrong expectation (a malformed line); the test was corrected and the decoder was left as is.

## 4. Firebase security findings

- **Fixed:**
  - parent unpair authorization;
  - no data recreation after deletion;
  - icon payloads size-capped and child-only;
  - history size bounded;
  - time-approval double grant;
  - parent-write denial on child-owned documents.
- **Residual risks** (not solvable safely on the current free infrastructure without server code):
  - No server-side rate limiting of pairing-code guesses. Codes are 6 characters, single-use and expiring, and the collection can't be listed. App Check would raise the cost of scripted abuse but **is not rate limiting**. Enabling App Check (Play Integrity) is recommended as an owner decision.
  - The status document's fields other than `history` aren't schema-validated.
- **Not deployed:** the rules changes. The owner runs `firebase deploy --only firestore:rules` after review. `.firebaserc` points at `scroll-guard-c5561`.

## 5. Device verification procedure (to run when the phone is connected)

1. Install `app/build/outputs/apk/debug/app-debug.apk`.
2. Enable Accessibility.
3. Start `adb logcat -s SG-WIN BlockerAccessibilityService EnforcementCoordinator`.
4. Activate Focus Mode with YouTube and Instagram restricted.
5. Script 100 transitions with `adb shell input keyevent KEYCODE_APP_SWITCH`, card taps, `KEYCODE_HOME`, `monkey -p` relaunches, and a HyperOS floating-window toggle.
6. Record for each transition:
   - time from the `SG-WIN covers=[…youtube…]` line to the screenshot showing the cover;
   - any frame showing Shorts;
   - any overlay over the launcher, Recents or Instagram (stale);
   - two block surfaces at once;
   - crashes or ANRs (`FATAL EXCEPTION`, `ANR in com.scrollguard`).
7. Repeat with split screen, PiP and the Hidden Apps launcher.
8. To confirm the overlay permission is unnecessary:
   - revoke "Display over other apps" with `appops set com.scrollguard SYSTEM_ALERT_WINDOW ignore`;
   - repeat a block;
   - if `BlockActivity` still appears, or the overlay covers the app, remove the manifest permission.
9. **Pairing** (needs a second device): pair, then for each of these states change a rule on the parent and time how long the child takes to apply it:
   - screen closed;
   - app swiped from Recents;
   - after a reboot.
10. **Unpair and delete:** unpair from the parent and check that the child is released within seconds. Delete the parent account and check the Firestore console shows no `families/{id}` documents.

## 6. Performance and scalability (planning estimates, not guarantees)

**Workload per paired child per day:**

- status writes: at most 24 heartbeats plus one per real change, down from 96;
- catalog: at most 1;
- icons: one-time ≈ 100–200 small writes, then only changed apps.

**Parent reads:** one per status change while the dashboard is open.

| Scale (active paired children) | Writes/day (≈ 30 per child) | Fits the free Spark tier (20 k writes/day)? |
|---|---|---|
| 1 K | ≈ 30 k | No — Blaze needed (≈ cents/day) |
| 10 K | ≈ 300 k | Blaze |
| 100 K | ≈ 3 M | Blaze, order of $5/day at list price |
| 1 M | ≈ 30 M | Blaze, order of $50/day; consider batching or FCM-triggered pulls |

- **Pricing has not been re-verified this session** (no network). Check current Firestore pricing before planning.
- **Personal mode makes no network calls at all.**
- **Other optimizations in this pass:**
  - listener leak removed;
  - icons fetched once and cached;
  - no per-second cloud writes anywhere.

## 7. Remaining defects and owner decisions

| Item | Owner action |
|---|---|
| Device validation (§5) | Connect the phone, plus a second device for pairing |
| Deploy firestore.rules | Owner approval |
| Privacy-policy URL in the app still points at `scrollguard-aba84.web.app` | Deploy `public/privacy-policy.html` to the new project's Hosting and update `ui_privacy_policy_url` |
| Crashlytics is on by default (disclosed) | Decide opt-in vs. disclosed default; Data Safety must match |
| App Check | Decide whether to enable Play Integrity |
| Personal vs. Family product flavors | Evaluated in `docs/compliance/PLAY_SUBMISSION_PACKAGE.md` §8; needs a decision (package IDs and Firebase are unchanged) |
| Release signing keystore | Owner-held; `keystore.properties` absent |
| 1,000-message motivation library | Antigravity to deliver in the documented TSV format |
| UI follow-ups (Setup Guide overlay row, analytics labels, report screens) | Antigravity (see contracts) |
| Legal review of the privacy policy, terms and children's sections | External |
| Test-data cleanup in Firebase | Delete `sgtest.parent.1796122237@example.com`, `families/sgprobe-NcGH7YBxIANAnyWELsuTub0Y9CM2`, and leftover anonymous users |

## 8. Release blockers

1. On-device validation of the enforcement changes (§5) has not been run.
2. Rules not deployed; privacy policy not published at the URL the app links to.
3. Release signing.
4. Play Console declarations: Accessibility, Data Safety and target audience. Drafts are in `docs/compliance/`.

Production readiness is **not** claimed.
