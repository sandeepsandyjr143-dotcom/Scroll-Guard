# MinuteMine 1.0: final release audit (2026-12-28)

- Package `com.sahix.minutemine`, versionCode 1, versionName 1.0, minSdk 26, targetSdk 36.
- Branch `main` (production). The audited code is commit 0773c80; on 2026-12-30 the repository was reduced to `main`, `family` and `dev` (see docs/agent-coordination/BRANCH_WORKFLOW.md).
- Method: code and manifest inspection, a release build, unit tests and lint, live HTTP checks of the website, and the official Google Play Help pages listed in PLAY_CONSOLE_SUBMISSION_GUIDE.md.
- **No physical device or emulator was available in this pass.** Nothing below is marked as device-tested.

## Build gate (this commit)
- Command: `gradlew --offline clean testDebugUnitTest testReleaseUnitTest lintDebug lintRelease assembleDebug assembleRelease bundleRelease`
- Results (2026-12-30): **BUILD SUCCESSFUL**.
  - testDebugUnitTest: 293 tests, 0 failures, 0 errors.
  - testReleaseUnitTest: 293 tests, 7 skipped (debug-only Room migration tests), 0 failures.
  - lintDebug and lintRelease: 0 errors, 207 warnings each.
- Artifacts:
  - `app-debug.apk`: 9,177,921 bytes.
  - `app-release-unsigned.apk`: 4,439,562 bytes, SHA-256 `2a5b8495c55019f612158062758c22aa70b10752fa18e16e0f65aac624838868`.
  - `app-release.aab`: 5,261,399 bytes, SHA-256 `42378970aa5336d7602c49141724fcd6146f7b20c8d3cd737ae90baaeb053385`. It is **UNSIGNED** (`jarsigner -verify`: "no manifest").
- aapt2 badging of the release APK: `com.sahix.minutemine`, versionCode 1, versionName 1.0, targetSdk 36.
- Release minification and resource shrinking are on (`minifyEnabled true`, `shrinkResources true`).

## 1. Verified working (code, build or live HTTP evidence)

| ID | Area | Evidence |
|---|---|---|
| V-01 | Family Mode preserved separately | Branch `family` (5cef25c) on `mine`, plus the offline bundle `MinuteMine_Backups/minutemine-family-archive-v1.bundle`. The duplicate archive branches and tags were removed in the 2026-12-30 cleanup. |
| V-02 | Release is Personal-only | No Firebase, Firestore, GMS, Google Sign-In, google-services plugin, billing, Bluetooth, NSD or Wi-Fi P2P code, and no HTTP client, in `app/src/main`. Release dependency tree: 0 matches for firebase, gms, analytics, ads or okhttp. A clean checkout builds offline without `google-services.json`, as this gate shows. |
| V-03 | Application ID | `applicationId "com.sahix.minutemine"` (`app/build.gradle`). The Kotlin namespace stays `com.scrollguard`. Task affinities use `${applicationId}`. Exported components are only `MainActivity` (launcher) and `BlockerAccessibilityService` (protected by `BIND_ACCESSIBILITY_SERVICE`). There are no content providers in the source manifest. Future updates must keep this ID and the same upload key. |
| V-04 | Permissions (release merged manifest) | Requested: FOREGROUND_SERVICE, FOREGROUND_SERVICE_SPECIAL_USE, PACKAGE_USAGE_STATS, POST_NOTIFICATIONS, RECEIVE_BOOT_COMPLETED, SCHEDULE_EXACT_ALARM, SYSTEM_ALERT_WINDOW, VIBRATE, WAKE_LOCK, and the internal `com.sahix.minutemine.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`. Absent: INTERNET, ACCESS_NETWORK_STATE, AD_ID (removed), USE_FULL_SCREEN_INTENT (removed), QUERY_ALL_PACKAGES, camera, microphone, location, Bluetooth, contacts, SMS, call log, storage and device admin. `ManifestPermissionsTest` enforces this list. Package visibility is limited to `<queries>` for LAUNCHER, HOME, SHOW_ALARMS, SET_ALARM and SHOW_TIMERS. |
| V-05 | Backup | `allowBackup="false"`. `dataExtractionRules` exclude the root, file, database, sharedpref and external domains for both cloud backup and device transfer (`res/xml/data_extraction_rules.xml`, `ManifestPermissionsTest.appDataIsNeverBackedUpOrTransferred`). Limitation: copies made by OEM or computer backup tools outside Android's backup framework are outside the app's control; the data-deletion page says so. |
| V-06 | Retention values | Usage summaries: 7 days (`UsageHistory.RETENTION_DAYS = 7`, pruned on every write). Sleep report: one night (a fixed set of keys, overwritten each night). Messages: 300 (`CommitmentRepository.RECENT_LIMIT`). Questions: 40 (`RECENT_Q_LIMIT`). Block events and usage records: kept until history is cleared, all data is deleted or the app is uninstalled (no pruning query). The Privacy Policy table matches. |
| V-07 | Accessibility scope | Event types are `typeWindowStateChanged` and `typeWindowsChanged` only. The code reads window bounds, the window type and the root node's `packageName`. It does not read node text, children or view IDs, and makes no `performAction`, `dispatchGesture` or screenshot calls (grep of `BlockerAccessibilityService.kt`). `canRetrieveWindowContent` is required because `getRoot()` and `rootInActiveWindow` return null without it, and they are the only per-window package source, so it was **not** narrowed. `isAccessibilityTool` is not set. |
| V-08 | Accessibility disclosure | `AccessibilityIntroActivity` stage 1 comes before every route into Accessibility settings: `SetupGuideActivity` only opens the intro, and the walkthrough is reached only from stage 2. It states what is read, why, where it is stored, that nothing is shared, what is not read, how to revoke it, and what happens on decline. The buttons are **Agree and open settings** and **Not now**. |
| V-09 | Foreground service | `TimerService` (specialUse, subtype "App usage timer and blocker"). It starts only on the user's Focus-session START, or RESUME of a running session after a reboot or update. It shows an ongoing notification and stops itself (`stopForeground` and `stopSelf`) when the session ends, on RESET, or on Delete all data. |
| V-10 | Never-blocked surfaces | `InstalledAppRepository.STATIC_EXEMPT` covers System UI, Settings, the package installers, permission controllers, emergency, Safety Hub, phone and telecom. Every installed HOME launcher, MinuteMine itself and the default dialer are added at runtime. `PolicyResolver` returns Allowed for exempt packages. |
| V-11 | Commitment challenge | Standard 2 maths, 2 logic and 1 general knowledge (`ChallengeSpec(2,2,1)`). Sleep is 4/4/2 (`ChallengeSpec(4,4,2)`, owner decision 2026-12-28, kept). Stages and answer positions are shuffled. There is a 60 s per-question deadline (`PinActivity.QUESTION_DEADLINE_MS`), an accessible no-maths mode, an Off mode, and FLAG_SECURE. The change is applied only after completion, through the write-ahead journal (`CommitmentExecutionJournalTest`). |
| V-12 | Data deletion code paths | Delete all (`LocalDataEraser.Scope.ALL`: alarms, bedtime alarm, focus session and service, WorkManager, notifications, all Room tables, every SharedPreferences file and caches, then a clean restart). Also: clear history, clear promise, delete one task (cancels both alarms and the notification), and clear completed tasks. If commitment verification guards active limits, the in-app shortcut explains why and offers **Open App info** (Clear storage) at once. Android Clear storage and Uninstall are never blocked. |
| V-13 | Website (Vercel) | HTTP 200, HTTPS and public for `https://sahix-minutemine.vercel.app/minutemine`, `/privacy-policy`, `/data-deletion`, `/terms` and `/support`. The CSS returns 200. Trailing slashes return 308 to the canonical page, and `/` returns 307 to `/minutemine`, with no loops. Headers include CSP, HSTS and nosniff. No `Set-Cookie`, no scripts and no third-party resources. Every internal link and anchor resolves (script check). |
| V-14 | Target API | Play requires API 36 for new apps from 31 Aug 2026 (answer/11926878); the app targets 36. |

## 2. Fixed in this release

| ID | Severity | File / URL | Original problem | Fix | Test | Result |
|---|---|---|---|---|---|---|
| F-01 | **Critical** | `res/values/strings.xml` (four URLs) | The app's Privacy Policy, Terms, Support and Data-deletion links pointed to `https://sahix.in/minutemine/...`, which all return **404**. sahix.in redirects to www.sahix.in, which is served by a different Vercel account's SPA. | The links now point to the verified `https://sahix-minutemine.vercel.app/minutemine/...` pages, as the brief allows ("use the verified permanent Vercel URLs consistently until resolved"). | New `PublicLinksTest`: each URL equals the deployed base plus the page, and the page exists in `docs/website/minutemine`. Live curl check. | PASS: PublicLinksTest, live 200 ×5 |
| F-02 | High | `privacy-policy.html` | The policy covered only the app. It did not disclose website hosting (Vercel request data) or support email handling, and its summary implied that no data was involved anywhere. | Added Part A (app), Part B §13 (Vercel hosting: IP address, browser type and URL processed under Vercel's policy; no cookies, analytics or third-party scripts) and Part C §14 (support emails). Clarified the network sentence about the browser and Google Play. | Live fetch shows the new sections. | 200, content present |
| F-03 | Medium | `support.html` | The Accessibility step told every user to use "Allow restricted settings", which applies only to sideloaded installs. | Labelled it as applying only to installs from outside Google Play, and said that Play installs don't need it. | Live fetch | Present |
| F-04 | Medium | `support.html`, listing draft | Listed an "Always Blocked" rule that the UI hides (`rbAlwaysBlocked.visibility = GONE`). | Removed it; the documented rule types match the dialog (Repeating Focus Cycle, Daily Allowance). | Code check | Done |
| F-05 | Medium | `UsageHistoryStore.kt` | `clear()` used `apply()`, so a failed delete could not be reported, and `LocalDataEraser` would report success. It also held the dead Family-sync parser `parseRemote` and a "child-device / unpair" KDoc. | `clear()` now uses `commit()` and `check`. Removed `parseRemote` and fixed the KDoc. | Unit tests (gate) | PASS (293/293) |
| F-06 | Medium | `SleepModeController.clearHistory`, `CommitmentRepository.clearPersisted` | The result of `commit()` was ignored, so the same silent-success risk applied. | Both now `check` the commit, so a failure shows "Some local data could not be deleted". | Unit tests (gate) | PASS (293/293) |
| F-07 | Low | `TasksActivity.kt` | "Delete task" deleted at once from both menus, with no confirmation. | Added a "Delete task?" confirmation on both paths. | Compile and lint (gate) | PASS, 0 lint errors |
| F-08 | Low | `strings.xml` `settings_clear_local_data` | The Settings row said "Clear local data" but runs **Delete all app data**. | Relabelled it "Delete all app data". | Lint (gate) | PASS, 0 errors |
| F-09 | Low | `SetupGuideActivity.kt`, `InstalledAppRepository.kt`, `UsageHistory.kt` | Dead `openAccessibilitySettings()` (a route that bypassed the disclosure, though unused), and comments that referred to Family parent/child sync. | Removed the dead method and updated the comments. | Compile (gate) | PASS |
| F-10 | Low | `index.html`, `privacy-policy.html` | "never blocked" wording. The internal Jetpack permission was not mentioned. | Reworded to "excluded from blocking" (code-backed). Documented `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`. | Live fetch | Done |
| F-11 | Low | `MINUTEMINE_1_0_RELEASE_REPORT.md` | Listed the sahix.in URLs as the live links. | Updated to the Vercel URLs and recorded the blocker. | — | Done |

## 3. Remaining issues

| ID | Severity | Item | Detail | Owner action |
|---|---|---|---|---|
| R-01 | High | sahix.in custom domain | `sahix.in/minutemine/*` returns 404. The domain is in another Vercel account; `vercel domains inspect sahix.in` says "You don't have access". It was not changed, and no DNS was touched. | In the project that serves www.sahix.in, add rewrites `/minutemine` → `https://sahix-minutemine.vercel.app/minutemine` and `/minutemine/:path*` → `https://sahix-minutemine.vercel.app/minutemine/:path*`, then redeploy. **Do not** move sahix.in DNS to the sahix-minutemine project, because that would replace the whole site. The app keeps the Vercel URLs, which stay valid after the rewrite. |
| R-02 | **Critical for upload** | Signing | There is no `keystore.properties` and no signing environment variables. `app-release.aab` and `app-release-unsigned.apk` are **UNSIGNED**. | Provide the upload keystore locally (never committed), then rebuild and verify with `apksigner` / `bundletool`. With Play App Signing, choose the upload key carefully; it must be kept for all future updates. |
| R-03 | Medium | Identity | "SAHIX Systems Engineering" and `info@sahix.in` were chosen by the owner earlier. sahix.in has an MX record (`smtp.secureserver.net`), so mail can be routed, but no mail was sent, so it is not verified that the mailbox works. There is no registered legal suffix, address or jurisdiction, and none was invented. | Confirm the legal name and that the mailbox is monitored. The Play developer-account name should match. |
| R-04 | Medium | Runtime network test | The absence of INTERNET is a strong guarantee: Android denies sockets to apps without it. Runtime traffic was still not observed on a device. | Run D-09 below. |
| R-05 | Low | FGS notification has no Stop action | The user stops the session in the app (the notification opens it). With verification on, ending early needs the chosen challenge; verification can be turned off. | Keep, and describe it in the FGS declaration (done in the guide). |
| R-06 | Low | Usage-history pruning happens on write | If no new usage is recorded, days older than 7 stay until the next write. The policy now says "removed each time a new day's usage is saved". | None |
| R-07 | Low | Block events and usage records are not time-limited | Disclosed as "until you clear history". | Optional future: add a retention limit. |
| R-08 | Info | Brief asks for "exactly five questions" | Sleep-weakening operations use 10 (4/4/2) by owner decision on 2026-12-28; everything else uses 5 (2/2/1). Not changed. | None, unless the owner reverses it |
| R-09 | Info | Antigravity worktree | It has an uncommitted `docs/ui/GOOGLE_PLAY_DATA_SAFETY.md`. It was not touched (read-only for this agent). Reconcile it with PLAY_CONSOLE_SUBMISSION_GUIDE.md before using it. | Owner or Antigravity |

## 4. Play Store declaration requirements
See `docs/release/PLAY_CONSOLE_SUBMISSION_GUIDE.md`, items A–Q and the Data-safety verification, and `docs/release/PLAY_STORE_LISTING.md`. Declarations that need the owner:
- Accessibility API form plus video
- Foreground service (special use) form plus video
- Health apps form (recommendation: declare Sleep Management)
- Content rating questionnaire
- Target audience (recommendation: 18+)
- Trader status
- Data safety (recommendation: no collection, no sharing)
- Government app (No)
- Financial features (none)
- App access (no login)
- Ads (No)

## 5. Owner confirmations required
1. Legal developer name, and that the info@sahix.in mailbox works (R-03).
2. The sahix.in rewrite, or access to that project (R-01).
3. The upload keystore (R-02).
4. Target audience, content rating answers, trader status, the Health declaration choice, and the government-app answer.
5. Optionally remove "If you are a child, ask a parent…" from `intro_why_not_collected` if the audience is 18+.
6. Record and upload the Accessibility and FGS videos (checklists in the guide).

## 6. Physical-device testing pending (all NOT TESTED)

Suggested matrix:
- Android 8.0 (API 26)
- Android 12
- Android 14
- Android 15
- Android 16 (target)
- Samsung One UI
- Xiaomi/POCO HyperOS (POCO F6 a2735d20 is available to the owner)
- OnePlus/OPPO

| ID | Test | Expected |
|---|---|---|
| D-01 | First launch, onboarding and setup in airplane mode | Everything works; no network prompts |
| D-02 | App picker shows real icons; create and edit Repeating Cycle and Daily Allowance rules | Saved; the block screen appears at the limit; the cooldown counts down; no double counting across split-screen and Recents |
| D-03 | Midnight rollover and a time-zone change during an allowance | The daily quota resets once; no free time is gained |
| D-04 | Focus session start, block, end; notification visible; reboot during a session | It resumes after the reboot; the notification disappears at the end |
| D-05 | Tasks: gentle and attention reminders, unlocked and locked, snooze, complete, overdue, reboot, exact-alarm denied, notifications denied | Recorded per OEM as PASS, FAIL or BLOCKED (do not assume the attention screen appeared) |
| D-06 | Sleep Mode across midnight; allowed apps; free time; morning report; alarm and clock app reachable; emergency dial | As configured |
| D-07 | Commitment: 5 questions (Sleep 10); a timeout fails the question; cancel keeps the old setting; Save/Delete cannot bypass it; accessible mode | Change applied only after success |
| D-08 | Delete all app data, then reopen, force-stop, reboot and wait 15 minutes (WorkManager) | Nothing reappears; no alarms fire |
| D-09 | Network: `adb shell dumpsys netstats detail` / data-usage screen for the app's UID after a full test session, or an emulator with a proxy | 0 bytes from the app's UID; browser traffic only when a link is tapped |
| D-10 | Revoke Accessibility, Usage access, notifications and display-over-apps one at a time | A health banner shows; no crash; Settings is reachable |
| D-11 | Clear storage and uninstall while a session and commitment are active | Both succeed |
| D-12 | Battery: 24 h with a session and Sleep Mode, using Android's battery screen | Record the observation only; no figures are invented |
| D-13 | Website on a phone browser and a desktop browser | Readable; tables scroll; links work |
