# 17 — Test report (release/mm-rc1)

Date 2026-12-22. Machine: Windows 11, JDK 17.0.21, Gradle offline, AGP 8.2.2.

## Automated (actually run)

| Command | Result |
|---|---|
| testCombinedDebugUnitTest | **PASS** 256/256 |
| testPersonalDebugUnitTest | **PASS** 256/256 |
| testPersonalReleaseUnitTest | **PASS** 252 + 4 skipped (schema-based migration tests need debug-only assets; they pass in debug) |
| lintCombinedRelease / lintPersonalRelease | **PASS** 0 errors, 268 warnings |
| assemble{Combined,Personal}{Debug,Release} | **PASS** (release APKs unsigned) |
| bundle{Personal,Combined}Release | **PASS** (unsigned AABs) |
| Merged manifest audit | **PASS** — personal: no INTERNET/network/camera/Bluetooth/GServices, no isMonitoringTool, no AdminReceiver, 5 exported components (launcher + 4 permission-guarded) |
| Native libraries / 16 KB | **PASS** — no `.so` in either AAB |
| Instrumentation tests | **NOT TESTED** (no device attached) |
| Firestore emulator rules tests | **NOT TESTED** this session |
| bundletool build-apks / install-apks | **NOT TESTED** (bundletool unavailable offline) |

New tests this cycle: ParentLimitChangeTest (pause cleared by daily-cap write; report throttle), TaskNotifierTapTest (tap → reminder screen).

## Physical device (POCO F6 24069PC21I, HyperOS 3, Android 16)

| Item | Result | Note |
|---|---|---|
| Root cause of "Not working" after Clear all | **PASS (diagnosed)** | adb exit-info OneKeyClean/SwipeUpClean; dumpsys accessibility Crashed services, Bound {} |
| Combined debug APK (built from e9134d1) installed with `adb install -r`, data kept | **PASS** | 22:01; versionName 1.0 |
| Accessibility service rebinds after update | **PASS** | dumpsys: Bound MinuteMine Blocker, Crashed {} |
| Clear-all detection + alert + parent report on device | **NOT TESTED** | needs owner present (would stop the blocker on the owner's phone) |
| Reminder over Instagram/YouTube/launcher, screen off, locked, Battery Saver | **NOT TESTED** | |
| FLAG_SECURE screenshot/recording/Recents | **NOT TESTED** | |
| Family matrix steps 1–20 (parent 0 min → 5 min, usage sync, exhaustion, reconnection, reboot, offline) | **NOT TESTED** | needs 2 authorised devices |
| 100 reopen attempts, latency, battery | **NOT TESTED** | |
| Screen sizes 320–600dp, Android 13/14/15 | **NOT TESTED** | |

Compilation is not functional proof. Device validation is the main open gate (30).
