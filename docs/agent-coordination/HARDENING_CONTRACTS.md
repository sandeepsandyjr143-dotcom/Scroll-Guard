# Hardening contracts for the UI layer (Antigravity)

Branch: `feature/mm-hardening`, based on `integration/sg-release` at `ecf5a5d`.
Owner of everything below: core (Claude Code). The presentation is Antigravity's.
This file lists every shared-file change and every new interface the UI may bind to.
Existing view IDs are preserved.

## 1. Block surfaces (enforcement)

- **`WindowPlanner`** (`engine/WindowPlanner.kt`, pure) decides each accessibility pass.
  - Every visible restricted window is covered at once by a focus-less `TYPE_ACCESSIBILITY_OVERLAY`, built in `BlockerAccessibilityService`.
  - `BlockActivity` is started only when a restricted app is the top full-screen window.
  - The UI must not start `BlockActivity` itself.
- **Overlay content is core-built (not themed).** It shows:
  - title `core_pane_blocked_title` ("%1$s is paused");
  - `BlockActivity.messageFor(reason)`;
  - countdown `core_cover_unlocks_in` ("Unlocks in %1$s");
  - button `core_pane_go_home`.
- **Small windows get a compact layout.** The message is hidden below 360×280 dp, and the countdown and button below 200×170 dp.
- **Ask:** if you restyle the block experience, restyle `BlockActivity`. Tell core if overlay colours should follow the theme. It is a plain view tree today, `rgb(17,17,17)` with orange `#F28C28`.

## 2. Protection health — `AppRulesRepository.health: StateFlow<EnforcementHealth>`

`EnforcementLevel` now has these values:

| Level | Meaning | Suggested UI |
|---|---|---|
| `ACTIVE` | Accessibility running, rules loaded | no banner |
| `DEGRADED` | Working, but battery optimisation may let the OS stop it | calm warning |
| `INACTIVE` | Accessibility off / not running (= Disabled) | red, link to setup |
| `INITIALIZING` | Rules loading after start; last-known blocks are enforced meanwhile | neutral "Starting…" |
| `RECOVERY_REQUIRED` | Rules could not be loaded after 5 retries (last-known blocks still enforced) | warning + "reopen to retry" |

- `overlayPermission` is still reported but is **no longer required**. `MainActivity` hides `btnOverlay`.
- **Ask:** remove or hide the Setup Guide's overlay row (`tvOverlayCheck` / `btnOverlayAction`). It no longer gates completion.
- The manifest `SYSTEM_ALERT_WINDOW` entry will be removed after HyperOS on-device confirmation.
- `usageAccessGranted` is optional. Do not show it as an error.

## 3. Per-app timer editing — `ui/rules/MinuteDuration`

- `MIN = 1`, `EDITOR_MAX = 180`, `ceilingFor(saved)`, `parse(text, ceiling)`, `format(min)` ("7m", "1h 13m").
- `AppTimerSettingsDialog`:
  - ±1-minute steppers with press-and-hold repeat;
  - tap `tvAllowedMinutes` / `tvBlockMinutes` to type a value;
  - values shown formatted.
- **Strings changed:** `rule_*_explanation` placeholders `%2$d`/`%3$d` → `%2$s`/`%3$s`.
- **New strings:** `core_enter_minutes_title`, `core_minutes_range_hint`, `core_minutes_range_error`.

## 4. Parental app picker (`ParentalAppPickerActivity`)

- **New view:** `btnConfirmSelection` (MaterialButton, bottom; `rvApps` now ends above it).
- **Selection:** nothing is written until Save.
  - The diff against the rules at load time is written on Save.
  - Back or Up with unsaved changes shows a discard dialog.
  - The selected count appears in the toolbar subtitle.
- **New strings:** `core_picker_*`.

## 5. App icons — `icons/AppIconLoader`

- `AppIconLoader.bind(icon: ImageView, monogram: TextView, familyId: String?, packageName: String, label: String)`
  - Recycling-safe.
  - Shows the genuine icon, or the monogram letter as a fallback.
- **Layouts:** `item_parental_picker.xml` and `item_parental_app.xml` wrap `tvMonogram` in a FrameLayout with a new `ivAppIcon`.
- Both adapters expose `var familyId`.
- `AppIconLoader.clear(context)` runs on sign-out, unpair and deletion.

## 6. Child usage reporting — `reporting/ChildUsageReport`

- `ChildUsageReport.build(policies, consumedToday, childDay, history, lastSyncMs, nowMs)` returns:
  - `rows`: today, limit (incl. today's bonus), remaining, `Status`;
  - `stale` (last sync more than 30 min ago);
  - `yesterday`, `last7Days`, `last30Days`, each a `Period` with `coveredDays` / `complete`.
- **Inputs from `families/{id}/status/current`:**
  - `consumedByPackage.{pkg}.consumedSeconds`
  - `consumedEpochDay`
  - `history` (parse with `UsageHistoryStore.parseRemote`)
  - `lastSeen` (Timestamp → ms)
- **Display rule:** when `!period.complete`, say "based on N of M days". Never extrapolate.

## 7. Analytics — `analytics/AnalyticsCalculator`

- `summarize(records, today, days, zone)` returns a `Summary`.
- `consistencyPercent` is null when there is no data; the UI shows `core_no_data_dash`.
- "Discipline Score" now means: days with at least one completed Focus cycle ÷ observed days.
  - **Ask:** rename the label to "Consistency" or similar, with a one-line explanation.
  - **Ask:** label locked time "Focus lock time", not "time saved".

## 8. Motivation — `motivation/MotivationRepository`

- `messageForBlock(context, blockKey): Message?` gives the same message for one block event and the next in rotation for the following one.
- `prefs(context)` / `savePrefs(context, MotivationPrefs(enabled, tone, categories, childSafeOnly))` are the settings surface.
- **Library:** `app/src/main/assets/motivation/messages.tsv`
  - Format: `id<TAB>category<TAB>tone(calm|ambition)<TAB>childSafe<TAB>text`, max 280 characters.
  - Currently 12 original seed lines.
  - **Ask:** drop the approved 1,000-message library here in this format, with stable IDs.

## 9. Parental navigation

- `ParentalControlActivity.navigateBack()` handles both system Back and toolbar Up, one screen at a time.
- Sign-out returns to the login screen and keeps the parent role.

## 10. Brand

- User-facing strings say MinuteMine, including the accessibility-service and device-admin labels (`core_service_label`, `core_admin_label`) and the notification channel names.
- Unchanged: package `com.scrollguard`, class names, channel IDs, database names and the Firebase project.
- `core_tagline` = "Every minute belongs to you."
- Icons and launcher art are yours.

---

# Hybrid family architecture (2026-12-03)

## 11. Family link modes and connection methods

Package `com.scrollguard.nearby`.

**Mode** — `FamilyLinkStore.mode(ctx)` / `setMode(ctx, mode, remoteFallbackAuthorized)`:

| Mode | Behaviour |
|---|---|
| `NEARBY_ONLY` | Firebase is never used (listeners, SyncWorker, catalog and tamper pushes are skipped) |
| `REMOTE` | The existing Firebase flow, unchanged |
| `HYBRID` | Nearby first. Firebase only when the parent explicitly authorised fallback (`remoteFallbackAuthorized = true`). The UI must ask for that authorisation explicitly. |

**Connection choice** — `FamilyLinkStore.manualTransport` / `setManualTransport(ctx, kind or null)`. `null` means automatic.

**`TransportKind` status:**

| Kind | Covers | Status |
|---|---|---|
| `LAN` | Same router, mobile hotspot, local-only hotspot | Implemented |
| `BLUETOOTH` | Classic RFCOMM | Implemented |
| `WIFI_DIRECT`, `BLE` | — | Defined but **not implemented**; show them as "coming later" or hide them |

**Availability for the UI** — `LanTransport.isAvailable(ctx)` and `BluetoothTransport.isAvailable(ctx)`. Bluetooth needs `BLUETOOTH_CONNECT` granted at runtime (Android 12+). Ask for it in context, only when the user picks Bluetooth.

## 12. Nearby pairing and sync

**Child:**

- `NearbyChild.beginPairing(ctx, label): PairingPayload` — show `payload.encode()` as a QR code, with manual text entry as a fallback.
- The child hosts automatically from the accessibility service.
- `NearbyChild.requestTime(ctx, pkg, minutes)` — "Ask for more time" in nearby mode.
- `NearbyChild.lastSyncAt(ctx)`.

**Parent:**

- `PairingPayload.decode(scannedText)`, then `NearbyParentStore.accept(ctx, payload, mode)`.
- `NearbyParentStore.all(ctx)` lists nearby children.

**Per child (`NearbyParentStore`):**

| Call | Purpose |
|---|---|
| `setAppPolicy(pkg, fields)` | Same field names as Firestore apps docs (`enabled`, `label`, `allowanceSeconds`, `dailyLimitEnabled`, `cycleUsageSeconds`, `cycleCooldownSeconds`, `schedule`, `blockNow`) |
| `removeApp(pkg)`, `setEnabled(bool)` | Policy edits |
| `requests()`, `decide(id, approve, minutes?)` | Extra time; idempotent |
| `lastUsage()` | Per-day totals for restricted apps, today plus up to 7 days |
| `lastSeen()` | Time and transport of the last sync |
| `catalog()` | The child's apps; icons via `AppIconLoader.bind(..., familyId = store.familyId, ...)` |
| `requestUnpair()` | Unpairing |

**Syncing:**

- `NearbyParentClient.sync(ctx, store, manual?)` returns `Synced(kind)`, `Unreachable(remoteAllowed)` or `NotPaired`. Call it when the parent dashboard opens.
- `NearbySyncWorker` repeats it every ~15 min.
- Show "last synced X ago via Y" from `lastSeen()`, never a fake "connected" state.

## 13. Uninstall protection — `com.scrollguard.protection.UninstallProtection`

- `state(ctx)` returns `State(level, deviceAdminActive, isDeviceOwner, uninstallBlocked)`.
- **Levels:**
  - `NONE` — ordinary install.
  - `ADMIN_FRICTION` — Strict Mode. Removal still possible via Settings.
  - `DEVICE_OWNER_BLOCKED` — provisioned device only.
- `setUninstallBlocked(ctx, bool)` and `releaseDeviceOwner(ctx)` work only when the app is device owner. They require prior parent authorisation in the UI.
- **Copy rule:** never say uninstall is impossible. Explain that a factory reset always removes it.

## 14. Privacy changes

- Crashlytics, Analytics and Messaging are removed; the APK contains none of their classes.
- Personal Mode makes no Firebase calls from app code.
- **Still to audit:** the `FirebaseInitProvider` content provider still runs at app start. It initialises the SDK locally without network calls, as far as we know, but this has not been verified with a traffic capture.
