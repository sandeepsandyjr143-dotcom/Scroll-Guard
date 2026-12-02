# MinuteMine — Google Play submission package (draft, 2026-12-02)

**Status: DRAFT.** Every statement here must match the release build that's actually submitted.

**Policies not re-verified.** The policy pages listed in the brief could not be re-read this session (no network). Re-verify each section against the live Play policy pages before submitting.

Existing detailed documents are not repeated here: `DATA_SAFETY.md`, `DATA_INVENTORY.md`, `ACCESSIBILITY_SERVICE_COMPLIANCE.md`, `ACCOUNT_DELETION.md`, `FAMILIES_AND_CHILD_SAFETY.md`, `PERMISSIONS_AND_APIS.md`, `store_listing_copy.md`, `PLAY_STORE_SUBMISSION_CHECKLIST.md`. This file adds what changed in the hardening pass, plus the missing scripts.

## 1. Data Safety — changes from the hardening pass

| Data type (Play category) | Collected? | Shared? | Purpose | Optional? | Change |
|---|---|---|---|---|---|
| App activity → Installed apps | Yes, only on paired child devices | Not shared with third parties; visible to the paired parent | App functionality (parent chooses restrictions) | Required for Parental Control only | **Now also includes small 48 px app icons** |
| App activity → App interactions (time in restricted apps) | Yes, only on paired child devices | Parent only | App functionality | Parental Control only | **Retained up to 30 days of daily totals** (was today only) |
| Personal info → Email address, name | Parent accounts | No | Account management | Parental Control only | **Google sign-in adds account name** |
| Crash logs / diagnostics | Yes (Crashlytics) | No | Diagnostics | **Owner decision: opt-in or disclosed default** | unchanged |

- **Encrypted in transit:** yes, via Firebase TLS.
- **Deletion:** users can request deletion in-app (Delete My Account) and via the web flow (`ACCOUNT_DELETION.md`).
- **Personal mode:** sends nothing off the device. No rules, usage or analytics leave the phone.

## 2. Permission justification matrix (after this pass)

| Permission | Needed for | Asked when | Without it |
|---|---|---|---|
| Accessibility service | Detect the foreground app and its window bounds; show the block screen and overlays | When the user enables blocking | Blocking is unavailable. The timers and dashboard still open. |
| Usage Access (optional) | Recover usage after the service was stopped; usage in the app picker | When the user opts in | Unobserved time isn't charged. Enforcement still works. |
| Display over other apps | **No longer required** (accessibility overlays replace it) | Not requested | — Manifest entry to be removed after on-device confirmation |
| Notifications | Ongoing timer notification; accessibility-lost alert | In context | Silent operation |
| Battery optimisation exemption (recommended) | Keeps the service alive on aggressive OEMs | In setup, labelled Recommended | May be killed by the OS. Health shows DEGRADED. |
| Camera | QR pairing scan only | When "Scan QR" is tapped | Manual 6-character code |
| Device Admin (Strict Mode, optional) | Uninstall friction in Strict Mode only | When Strict Mode is enabled | Not used in personal default |

Nuclear and Strict modes never block permission revocation, Settings, uninstall or system security controls.

## 3. Accessibility declaration and prominent disclosure

**Declaration** (Play Console, Accessibility API, not an accessibility tool, `isAccessibilityTool` not set):

> MinuteMine uses the AccessibilityService API to detect which app is in the foreground (its package name) and where its window is on screen. This lets it enforce the focus sessions and per-app time limits the user configured, by showing a block screen over a restricted app. It does not read screen content, text, messages or keystrokes, takes no screenshots, and performs no actions on the user's behalf. Usage data stays on the device, except that a device the user paired as a child shares app names and icons, daily time in parent-restricted apps (up to 30 days) and protection status with the paired parent.

**In-app disclosure:**

- Show it before opening Accessibility Settings, in the same words as `accessibility_description`.
- Ask for affirmative consent with an "I agree" button.
- Back, dismissing the dialog or navigating away is **not** consent.

## 4. Accessibility demo video script (≈ 60 s, screen recording)

1. Open MinuteMine and show the dashboard.
2. Show the disclosure screen with its text. Tap **Agree**.
3. In Settings → Accessibility, enable MinuteMine Blocker.
4. Set a YouTube rule (1 min of use, 1 min cooldown).
5. Open YouTube, play for 1 minute. The block screen appears with the reason and the countdown.
6. Open Recents and tap YouTube. It is covered immediately.
7. Enter split screen. Only the YouTube pane is covered, and the other app stays usable.
8. Wait for the countdown to end. YouTube reopens.
9. Show that Settings, uninstall and the Accessibility toggle stay reachable throughout.

## 5. Parent–child demo script (two devices)

1. **Child phone:** Parental Control → Set up as Child. Show the code and the monitoring notice.
2. **Parent phone:** Create an account, or Continue with Google. Pair with the code.
3. **Parent:** Add apps. The child's real icons are shown. Select 2 apps and tap **Save**. Set YouTube to 15m per day.
4. **Child:** YouTube is blocked when the limit is reached. Tap "Ask for more time".
5. **Parent:** Approve 10 min. The child is unblocked within seconds. Show the usage report: today, yesterday, 7 days, with coverage.
6. **Parent:** Unpair. The child is released, and Firestore shows no family data.

## 6. Reviewer instructions and test access

- **Personal mode:** no login is needed. Steps 1–8 of §4.
- **Parental mode:** needs two devices, or a device plus an emulator. Provide a dedicated reviewer parent account. **Pending:** the owner creates it and stores the credentials only in Play Console's "App access" field, never in the repository.

## 7. Store listing (draft)

- **Title:** MinuteMine: Focus & App Limits
- **Short description (≤ 80 chars):** Every minute belongs to you. Timers and limits for distracting apps.
- **Long description (outline):**
  - per-app usage cycles and daily limits from 1 min to 3 h;
  - Focus sessions;
  - block screens that keep a promise;
  - optional parent supervision with a transparent child notice;
  - privacy: personal data stays on your phone.
  - Avoid any claim of universal or guaranteed blocking.
- **Release notes (this build):**
  - Fixed: restricted apps could briefly open from Recents or floating windows.
  - New: minute-by-minute timers up to 3 h.
  - Parents see real app icons and usage history.
  - Faster, safer unpairing.

## 8. Personal vs. Family flavors (evaluation, no change made)

**Option:** two Gradle product flavors sharing `engine/`, `rules/` and `enforcement`:

- **Personal:** no Firebase, no Auth, no child monitoring.
- **Family:** today's app.

**Pros:**

- The Personal listing has a far smaller Data Safety footprint.
- No monitoring-policy exposure.
- A clearer target audience.

**Cons:**

- Two listings, and two package IDs (one new).
- A separate Firebase app registration for Family, if its package changes.
- More release work.

**Recommendation:** worth doing before a broad launch, but it **requires owner approval**. It changes the package and distribution architecture, which the brief forbids without consent.

## 9. Submission checklist (status)

| Item | Status |
|---|---|
| Privacy policy live at the in-app URL | PENDING — owner deploy; URL still points at the old project |
| Terms of Service | PENDING — draft needed; legal review |
| Data Safety form updated per §1 | PENDING — owner |
| Accessibility declaration and video | PENDING — record per §4 |
| Target audience / Families | PENDING — the app is for adults/parents; the child device is supervised. Confirm the classification with legal. |
| Account deletion (in-app and web) | Implemented in-app; web request page per `ACCOUNT_DELETION.md` — PENDING publish |
| Signed release AAB | PENDING — keystore |
| Device validation | PENDING (MASTER_HARDENING_REPORT §5) |
| Closed testing (if required for a new personal developer account) | PENDING — check the account's requirements |

Play approval is not guaranteed.
