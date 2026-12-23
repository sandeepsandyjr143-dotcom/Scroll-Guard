# MinuteMine Personal Edition: Google Play submission package

This package replaces `docs/release/00–30` for the Personal Edition. Those documents describe the combined Family build; their Family-only parts are archived in `docs/archive/family/`.

Nothing here has been submitted. Submission, accepting agreements and publishing are owner actions (see `OWNER_ACTIONS_REQUIRED.md`). Google Play approval is not guaranteed.

## 1. App facts (from the source, branch `feature/minutemine-personal-sleep`)
| Item | Value |
|---|---|
| Application ID | `com.scrollguard` (unchanged) |
| versionCode / versionName | 1 / 1.0 (owner sets the release values) |
| minSdk / targetSdk | 26 / 36 |
| Account | None |
| Ads, payments, subscriptions | None |
| Network | No `INTERNET` permission in the merged manifest (`tools:node="remove"`, checked by `ManifestPermissionsTest`) |
| SDKs that transmit data | None. Firebase, Google Sign-In and zxing were removed. |

## 2. Permissions and why
| Permission | Purpose | Play declaration |
|---|---|---|
| `BIND_ACCESSIBILITY_SERVICE` (service) | Detects which app is in front, so the user's own limits, focus sessions and Sleep Mode can be enforced, and covers a restricted window | **Accessibility API declaration** (§3) |
| `PACKAGE_USAGE_STATS` | Measures time in apps for the user's own limits and insights | Usage Access, granted by the user in Settings |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` | Focus-session countdown while a session runs | Special-use FGS declaration (the subtype property is in the manifest) |
| `SCHEDULE_EXACT_ALARM` | Task reminders and the bedtime reminder at the time the user chose. Falls back to inexact alarms if not granted. | Exact alarm: user-set reminders |
| `POST_NOTIFICATIONS` | Task reminders, focus-session status, optional bedtime reminder | Runtime prompt, asked automatically at most once |
| `USE_FULL_SCREEN_INTENT` | **Policy risk.** Used only for task reminders the user marked "attention", and only when Android grants it | Full-screen intent declaration. Play limits this to alarm and calling apps. Be ready to remove it; heads-up notifications are the fallback (§6). |
| `RECEIVE_BOOT_COMPLETED` | Restore reminders and enforcement after a reboot | — |
| `VIBRATE` | One More Minute and task-reminder haptics | Normal permission |

**Removed:**
- network and internet;
- Wi-Fi, Bluetooth and camera;
- `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` (the app now opens the system battery screen instead);
- Device Admin;
- the advertising ID (removed explicitly).

## 3. Accessibility declaration (draft text)
> MinuteMine is a personal screen-time tool. With the user's permission, its accessibility service detects which app is open (package name and window position) so it can apply limits the user set: per-app usage cycles and cooldowns, daily limits, focus sessions and Sleep Mode. When a restricted app opens, it shows a block screen. It does not read screen text, messages, passwords or keystrokes, takes no screenshots, does not perform actions in other apps and sends nothing off the device (the app has no internet permission). The user can turn the service off at any time in Android Settings.

- `isAccessibilityTool` is **not** declared: MinuteMine is not an accessibility tool.
- A prominent disclosure is shown before the user is sent to Settings (`AccessibilityIntroActivity`, consent recorded).
- **Owner check required:** the config sets `canRetrieveWindowContent="true"`, but the code reads only the root node's package name. A reviewer may ask about this. Either justify it (the active-window package fallback) or test whether `false` still works on HyperOS before you submit.

## 4. Data safety (draft answers)
- **Data collected:** none leaves the device. Under Play's definition, "collected" means transmitted off the device. This app has no network access, so the answer is "No data collected".
- **Data shared:** none.
- **On the device only:**
  - app usage and rules;
  - Sleep history;
  - tasks;
  - an optional personal promise.
- **Deletion:** Settings › Clear local data, or uninstalling the app.
- **Security practices:** encryption in transit does not apply, because nothing is transmitted.
- **Do not claim** "zero data collection" in the store listing until the signed release artifact has been inspected: run `aapt dump permissions` on the release APK and do an SDK review (master brief §32).

## 5. Store listing (draft. Owner approves the final wording.)
**Short description (≤80 characters)**
> Offline screen-time limits, Sleep Mode and focus. No account, no ads.

**Full description (outline)**
- App limits you choose: allow 10 minutes, then a 5-minute break, then repeat. Or set a daily limit.
- Sleep Mode: a calm night with one shared free-time allowance. Calls, SMS and alarms always work.
- One More Minute (optional): reopening an app that is cooling down adds a little time.
- Focus sessions, tasks with reminders, and insights measured on your phone.
- Private by design: works offline, no account, no ads, no analytics.

**Avoid:**
- medical or sleep-health claims ("sleep better", "cure", "proven");
- invented ratings or user numbers;
- "zero data collection" before the check in §4.

## 6. Reviewer notes (draft)
1. No login is needed. Open the app, choose apps, and grant Accessibility and Usage Access when prompted.
2. To see a block, set a 1-minute usage cycle on any app, use it for one minute, and reopen it.
3. Sleep Mode: Sleep tab → turn it on → set bedtime a few minutes ahead.
4. Task reminders use normal heads-up notifications. A full-screen intent is used only if Android grants it.

## 7. Build and signing
- Use `./gradlew bundleRelease`. Signing comes from `keystore.properties`, which is outside source control and never committed.
- An unsigned or debug-signed bundle is **not** a production release.
- The owner uploads to a **closed test** first. Play's testing requirement for new personal developer accounts applies.

## 8. Known limitations to state honestly
- HyperOS / MIUI: "Clear all" in Recents can stop the accessibility service until the user re-enables it. The app cannot rebind it by itself, so the Setup guide shows how to lock the app in Recents and turn on Autostart.
- Block-screen latency depends on Android's event delivery. Measurements are pending on the physical device, so there is no "zero exposure" claim.
- Sleep "partial coverage" is reported when the app was restarted after a long gap during the night.
