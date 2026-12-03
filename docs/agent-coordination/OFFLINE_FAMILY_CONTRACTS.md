# Offline Family Contracts — published by Core (2026-12-03)

This is the file `docs/ui/FAMILY_CONNECTION_UI.md` is waiting for. The offline / nearby backend is
**implemented and merged** into `integration/mm-release`. The full API reference is
`HARDENING_CONTRACTS.md` §11–14. This page lists the UI that is still missing for production, in
priority order.

All APIs are in `com.scrollguard.nearby`, `com.scrollguard.protection`, `com.scrollguard.reporting`
and `com.scrollguard.analytics`. Call blocking or network work off the main thread
(`lifecycleScope.launch(Dispatchers.IO)`).

## A. Family setup — choose how to connect (before any login)

Show this after "Family Control" on the Welcome screen and the parent/child role choice:

| Option | Calls | Account? |
|---|---|---|
| **Nearby (no internet)** — same Wi-Fi, hotspot or Bluetooth | `FamilyLinkStore.setMode(ctx, NEARBY_ONLY, false)` | No |
| **Remote (internet)** — today's flow | `setMode(ctx, REMOTE, false)`, then the existing `ParentalControlActivity` login | Yes |
| **Both** — nearby first, internet when apart | `setMode(ctx, HYBRID, remoteFallbackAuthorized = <explicit checkbox>)` | Yes |

- Never preselect remote fallback. It must be an explicit, unchecked-by-default choice.

## B. Nearby pairing screens

**Child screen:**

- Get the code with `NearbyChild.beginPairing(ctx, deviceLabel)`.
- Show `payload.encode()` as a QR code, reusing the existing ZXing code, plus the same text for manual entry.
- Show a "Waiting for parent…" state.
- Paired = `ScrollGuardDatabase.parentalDao().observeConfig()` emits `isPaired == true` with `role == "child"`.

**Parent screen:**

- Scan the QR code (existing scanner) or paste the text.
- Decode it with `PairingPayload.decode(text)`. A null result means an invalid code; show an error.
- Then call `NearbyParentStore.accept(ctx, payload, mode)`.

## C. Nearby parent dashboard

Reuse the existing dashboard layouts where possible.

- **Data:**
  - List children with `NearbyParentStore.all(ctx)`.
  - Per child, read `label()`, `lastSeen()` (shows "Last synced 4 min ago via Wi-Fi") and `lastUsage()`.
  - Feed `ChildUsageReport.build(...)` to show Today, Yesterday and Last 7 Days, saying "based on N of 7 days" when coverage is partial.
- **App picker:**
  - Source is `catalog()`.
  - Icons: `AppIconLoader.bind(icon, monogram, familyId = store.familyId, pkg, label)`.
  - Save with `setAppPolicy(pkg, fields)`, using the same fields as the remote editor, so `AppTimerSettingsDialog` in PARENT mode needs only a nearby save path.
- **Requests:** list `requests()` with Approve and Deny buttons calling `decide(id, approve, minutes)`.
- **"Sync now" button:** call `NearbyParentClient.sync(ctx, store)` and show the result:
  - `Synced(kind)`: "Synced via Wi-Fi" or "Synced via Bluetooth".
  - `Unreachable(remoteAllowed = false)`: "Child phone not nearby. Changes will sync when you're on the same Wi-Fi or within Bluetooth range."
  - `NotPaired`: "Pairing missing — pair again".
- **Unpair:** `requestUnpair()`, then "Will unpair on next sync".

## D. Connection method setting (Settings → Family)

- **Options:** Automatic (recommended), Wi-Fi / hotspot, Bluetooth. Save with `FamilyLinkStore.setManualTransport(ctx, kind or null)`.
- **Availability:** show it from `LanTransport.isAvailable(ctx)` and `BluetoothTransport.isAvailable(ctx)`.
- **Bluetooth permission:** when Bluetooth is chosen on Android 12+, request `BLUETOOTH_CONNECT` with an explanation first ("Used only to talk to your family's other phone. MinuteMine does not scan for or track other devices.").
- **Not yet available:** Wi-Fi Direct and BLE. Hide them, or show them disabled as "coming later".

## E. Child "Ask for more time" (nearby)

When `FamilyLinkStore.mode(ctx) == NEARBY_ONLY`, the block screen's request button calls `NearbyChild.requestTime(ctx, pkg, minutes)` instead of writing to Firestore. The button reads "Request sent — your parent will see it next time your phones connect". Never say "sent instantly".

## F. Uninstall protection (Settings → Protection)

Read `UninstallProtection.state(ctx).level`:

| Level | Text to show | Action |
|---|---|---|
| `NONE` | "MinuteMine can be uninstalled like any app." | Offer Strict Mode (existing) |
| `ADMIN_FRICTION` | "Strict Mode makes uninstalling take an extra step in Settings. Anyone with the phone can still turn it off." | — |
| `DEVICE_OWNER_BLOCKED` | "This phone is set up as a managed family device. Uninstalling is blocked until a parent releases it, or the phone is factory reset." | Parent-only "Release" calls `releaseDeviceOwner(ctx)` |

Never claim removal is impossible.

## G. Motivation (done by Core in integration)

- `BlockActivity` → `MotivationalLibrary.pickForBlock(ctx, pkg, blockKey)` now delegates to the core engine.
- The Settings switch and category keep working unchanged.
- **Messages:** `assets/motivation/messages.tsv` holds Antigravity's 40 messages plus 12 Core seeds. Add more there with stable IDs.
- **Child devices:** only `childSafe=true` messages are shown.

## H. Analytics labels

Insights shows `AnalyticsCalculator` results:

- Label the score "Consistency" (days with at least one completed focus cycle ÷ days observed), not "Discipline Score".
- Label locked time "Focus lock time", not "Time saved".
- When `consistencyPercent == null`, show "—" plus "Not enough data yet".
