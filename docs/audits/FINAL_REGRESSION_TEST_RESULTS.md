# Final regression test results (2026-12-24)

Branch `hardening/final-production-20261224`. Build machine: Windows, JDK 17.0.21, Gradle offline. Command:
`./gradlew --continue clean testDebugUnitTest testReleaseUnitTest lintDebug lintRelease assembleDebug assembleRelease bundleRelease`. Result: **BUILD SUCCESSFUL**, 9 m 51 s.

## JVM / Robolectric

| Gate | Result |
|---|---|
| testDebugUnitTest | **278 tests, 0 failures, 0 errors**, 48 suites |
| testReleaseUnitTest | 278 tests, 0 failures, 7 skipped (Room migration tests: schemas are debug-only assets; they run and pass in debug) |
| lintDebug / lintRelease | 0 errors, 204 warnings each |
| app-debug.apk | 9,141,025 bytes |
| app-release-unsigned.apk | 4,417,020 bytes, **UNSIGNED** |
| app-release.aab | 5,241,070 bytes, **UNSIGNED** (no signing configuration on this machine) |
| Merged release manifest | FOREGROUND_SERVICE, FOREGROUND_SERVICE_SPECIAL_USE, PACKAGE_USAGE_STATS, POST_NOTIFICATIONS, RECEIVE_BOOT_COMPLETED, SCHEDULE_EXACT_ALARM, USE_FULL_SCREEN_INTENT, VIBRATE, WAKE_LOCK (WorkManager), DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION. **No INTERNET or network permissions.** Not debuggable. |

**New tests:**
- WindowIdentityTest (6)
- ChallengeSpecTest (5: the 10-question 4/4/2 set, no repeats, process death, confirm-only, exactly once)
- SleepSettingsGateTest (5)
- TaskNotificationIdTest (2)
- LegacyFamilyCleanupTest step tracking (1)

**Updated tests** (same assertions, new contract):
- TaskAttentionTest and TaskRepositoryTest now look up reminders by `TaskNotifier.notificationId`.
- LegacyFamilyCleanupTest now initializes WorkManager as a device does. The old code had hidden this step's failure under a blanket catch.

## Device matrix: owner POCO F6, HyperOS, Android 16

No device was connected during this session (`adb devices` was empty on every check). **Everything below is NOT TESTED.** No results were fabricated.

| # | Scenario | Status |
|---|---|---|
| 1 | Install over existing data: `adb install -r app-debug.apk` | NOT TESTED |
| 2 | Instagram during cooldown: launcher, Recents, notification, Dual App clone | NOT TESTED |
| 3 | Recents reopen: no frame of content exposed (screen record at 60 fps) | NOT TESTED |
| 4 | Floating YouTube / PiP / split screen: covered, follows bounds, removed when closed | NOT TESTED |
| 5 | No cover left over Recents or the launcher after the target is gone | NOT TESTED |
| 6 | Sleep: WhatsApp covered without flicker for 60 s; launcher, App finder, dialer, clock and settings never blocked | NOT TESTED |
| 7 | Sleep switch OFF: switch stays ON, dialog, 10 questions, confirm, then applied; cancel at Q5 leaves it unchanged; kill the process at Q9 leaves it unchanged | NOT TESTED |
| 8 | FLAG_SECURE: screenshot of the challenge is blank, other screens normal, TalkBack works | NOT TESTED |
| 9 | Task reminder: standard; attention while unlocked (heads-up); attention while locked (full screen if permitted); Start now, Snooze once, Complete, return to previous app | NOT TESTED |
| 10 | One More Minute: 3:20 + 1:00 = 4:20 on screen; 100 reopens, cap holds, no double counting | NOT TESTED |
| 11 | "Clear all" in Recents, then protection status honest; capture `adb shell dumpsys accessibility` and `adb shell dumpsys activity exit-info com.scrollguard` | NOT TESTED |
| 12 | Notifications: no duplicate health alert; DND respected; task #1 completion leaves the focus-session notification in place | NOT TESTED |
| 13 | Latency: `adb logcat -s SG-LAT` median / P95 / max | NOT TESTED |
| 14 | Battery: a 24 h batterystats run | NOT TESTED |

## Useful device commands

```
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb logcat -s SG-WIN SG-WINRAW SG-LAT BlockerAccessibilityService LegacyFamilyCleanup
adb shell dumpsys accessibility | grep -A3 -i scrollguard
adb shell dumpsys activity exit-info com.scrollguard | head -60
adb shell dumpsys notification --noredact | grep -A2 com.scrollguard
```
