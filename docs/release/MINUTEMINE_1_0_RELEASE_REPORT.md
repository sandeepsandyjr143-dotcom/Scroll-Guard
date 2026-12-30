# MinuteMine 1.0 (Sahix): release report

Prepared 2026-12-28 for the owner. Everything below was checked against the built release artifacts, except where it says NOT TESTED.

## Identity

| Item | Value |
|---|---|
| Application ID | `com.sahix.minutemine` (aapt2 badging of `app-release-unsigned.apk`) |
| Kotlin namespace | `com.scrollguard`, unchanged on purpose |
| Version | 1.0 (versionCode 1) |
| SDK levels | targetSdk 36, minSdk 26 |
| Signing | **UNSIGNED.** No release keystore is configured on the build machine. |

Note: `com.sahix.minutemine` is a new app for Android and Play. Installs of the old `com.scrollguard` debug builds do not upgrade to it, and their data does not carry over.

## Branches

| Branch | Content |
|---|---|
| `main` | Production code (since the 2026-12-30 cleanup; `release/minutemine-personal` and `hardening/final-production-20261224` were merged copies and were deleted). Fast-forward only; no force-push. |
| `feature/minutemine-family`, tag `minutemine-family-archive-v1` (5cef25c) | Family Mode preserved for future development. Never merge them into the release. |
| `backup/pre-rc-20261228` + tag `minutemine-pre-rc-20261228` | Snapshot taken before this work |

## Removed in this release pass

- Gentle/Nuclear strictness. Blocking is always strict: no back-dismiss, no per-package grace window, no Gentle-only daily emergency pass. The hidden toggle on Home is gone.
- Hidden Family remnants on the block screen: the "ask for extra time" button and the parent-override status line.
- `LegacyFamilyCleanup` (upgrade cleanup from the combined Family build). It cannot apply under the new application ID.
- Full-screen intent: the `USE_FULL_SCREEN_INTENT` permission (`tools:node="remove"`), `setFullScreenIntent`, and the readiness step for it.
- The old ScrollGuard Firebase-hosting web pages (`public/`) and the old Firebase-hosted policy URL inside the app.
- Removed earlier in the Personal conversion and still absent: Family dashboards, pairing, parent authentication, QR, remote control, synchronization, Firebase Auth/Firestore/Analytics/Crashlytics/Messaging, Google Sign-In, Family workers, receivers and permissions. `ManifestPermissionsTest.noDeviceAdminReceiverOrFamilyComponents` guards this.

## Added in this release pass

- Delete All App Data, from Settings and from Privacy Centre:
  - asks for confirmation;
  - cancels task and bedtime alarms, notifications, WorkManager jobs and the focus service;
  - clears Room, usage and Sleep history, every preference file and the cache;
  - restarts in a fresh process.
  - Test: `DeleteAllAppDataTest`.
- Backup exclusion: `dataExtractionRules` excludes all data from Android 12+ cloud backup and from device transfer, alongside `allowBackup=false`. Test: `ManifestPermissionsTest.appDataIsNeverBackedUpOrTransferred`.
- In-app links: privacy policy, terms, support and data deletion under `https://sahix-minutemine.vercel.app/minutemine/` (changed 2026-12-28: the sahix.in/minutemine paths return 404; see MINUTEMINE_FINAL_RELEASE_AUDIT.md).
- Crash-recoverable commitment execution. Attention reminders: live, queued, bounded, render-verified, with a readiness walk. Finer protection health.

## Release merged manifest: permissions

`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `PACKAGE_USAGE_STATS`, `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `SCHEDULE_EXACT_ALARM`, `SYSTEM_ALERT_WINDOW`, `VIBRATE`, `WAKE_LOCK` (from WorkManager), and `com.sahix.minutemine.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (an AndroidX internal signature permission).

**Absent:**
- `INTERNET` and `ACCESS_NETWORK_STATE`: the app cannot open network connections;
- `USE_FULL_SCREEN_INTENT`, `QUERY_ALL_PACKAGES`, `AD_ID`, `USE_EXACT_ALARM`;
- location, camera, microphone, contacts, SMS and Bluetooth.

Package visibility uses `<queries>` for LAUNCHER and HOME activities and clock intents only.

## Release runtime dependencies

AndroidX (appcompat, core-ktx, constraintlayout, recyclerview, lifecycle, Room 2.6.1, WorkManager 2.9.1, viewbinding), Material 1.12.0, Kotlin stdlib 1.9.22, Lottie 6.4.0 (bundled animations only; no `fromUrl` in the code), MPAndroidChart 3.1.0.

There is no Firebase, Google Play services, analytics, crash reporting, advertising or networking library (`:app:dependencies --configuration releaseRuntimeClasspath`).

## Build and test results (final gate)

See the final report message for the numbers from the last gate on the pushed commit.

The previous gate on 2a125d0 passed:
- `clean testDebugUnitTest` 291/0 failed;
- `testReleaseUnitTest` 291 (7 debug-only skips)/0 failed;
- `lintDebug` / `lintRelease` 0 errors, 206 warnings;
- `assembleDebug`, `assembleRelease` and `bundleRelease` built (release UNSIGNED).

## Play Data Safety: recommended answers

These are based on the release build above. Re-check them if the code changes.

- Does the app collect or share any of the required user data types? **No.** The data the app processes stays on the device and is never transmitted. Play's definition of "collect" means transmitting data off the device, and MinuteMine has no Internet permission.
- Is all collected data encrypted in transit? Not applicable, because nothing is transmitted.
- Can users request that data be deleted? There is no off-device data. The app offers in-app deletion, and the public page is `https://sahix-minutemine.vercel.app/minutemine/data-deletion`.
- Account creation: none, so no account-deletion URL applies.
- Ads: **No.** Target audience: a general audience, not designed for children. The owner must complete the Play target-audience questionnaire.

## Play policy: points needing the owner's attention

| Area | Status |
|---|---|
| Accessibility API | Core function (detect the foreground app and show the block screen); not declared as an accessibility tool. Needs the Play Accessibility declaration form plus a demonstration **video** (owner task). The prominent disclosure and consent screen exist (AccessibilityIntroActivity). |
| `SYSTEM_ALERT_WINDOW` | Kept on owner decision 2026-12-27 for blocking attention reminders. It is user-granted, and no overlay windows are drawn. Review risk remains (see `TASK_REMINDER_PERMISSIONS.md`). |
| Full-screen intent | Removed |
| `SCHEDULE_EXACT_ALARM` | User-granted special access; reminders still work inexactly without it. No `USE_EXACT_ALARM`. |
| `FOREGROUND_SERVICE_SPECIAL_USE` | Focus session timer. Play requires a declaration of the special use in the Console (owner task). |
| Usage access | User-granted, used for usage times |

## NOT TESTED (needs the owner's phone)

Fresh offline install and onboarding, blocking and cooldown accuracy, commitment success and failure, reminders including the HyperOS pop-up gate, reboot recovery, permission revoke and re-grant, Delete All App Data on a device, battery use, and R8 behaviour on a device. All are NOT TESTED in this pass.

## Remaining before submission (owner)

1. Release signing: provide the upload keystore locally (`keystore.properties`, never committed), then build the signed AAB.
2. Play Console: create the app `com.sahix.minutemine`, complete the store listing, Data Safety (above), content rating, target audience, the Accessibility declaration with video, and the foreground-service special-use declaration.
3. The pages are live on sahix-minutemine.vercel.app. If sahix.in/minutemine is wanted, add the rewrite on the sahix.in project; until then use the Vercel URL. Confirm the privacy-policy URL loads publicly before entering it in the Console.
4. Run closed testing as Play requires for new personal developer accounts.
5. Device regression on at least the POCO F6 and one other OEM.
