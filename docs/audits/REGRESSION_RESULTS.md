# Regression results: Personal Edition

Run 2026-12-23 on `feature/minutemine-personal-sleep` (after merging `feature/mm-ui-sleep`), JDK 17, AGP 8.2.2.

| Gate | Result |
|---|---|
| `testDebugUnitTest` | **258 / 258 passed**, 0 failures, 44 suites |
| `lintDebug` / `lintRelease` | 0 errors, 219 warnings each |
| `assembleDebug` | app-debug.apk (9.1 MB) |
| `assembleRelease` / `bundleRelease` | app-release-unsigned.apk (4.4 MB), app-release.aab (5.2 MB). **Unsigned**: no keystore in this worktree, so this is not a production release |

## Defects found by the new tests and fixed (the tests were not weakened)
- Sleep windows: wake-up time was computed as elapsed minutes from midnight, so it was 1 h off on DST nights (`dstSpringForwardNightIsShorterByAnHour`).
- Messages: one new headline duplicated the existing library, and one supporting line was too short (`PersonalMessagesTest`).
- `InstalledAppRepositoryTest.catalogPayload…` was removed together with the Firestore catalog upload it tested; that feature no longer exists.

## New or rewritten suites (Personal Edition)
| Suite | Tests |
|---|---|
| data.PersonalEditionMigrationTest | 3 |
| engine.OneMoreMinuteEngineTest | 7 |
| engine.ReopenDetectorTest | 5 |
| engine.sleep.SleepScheduleTest | 20 |
| feedback.HapticsPolicyTest | 2 |
| migration.LegacyFamilyCleanupTest | 3 |
| motivation.PersonalMessagesTest | 3 |
| notify.NotificationPolicyTest | 8 |
| protection.ManifestPermissionsTest | 3 |

## Not covered by unit tests (device pending)
Block latency (median / P95 / max), Recents and split-screen exposure, 100 rapid reopenings, a real overnight Sleep run, bedtime and task-reminder delivery and vibration, HyperOS "Clear all" recovery, Family notification removal on the owner's phone (`dumpsys notification`, `alarm`, `jobscheduler`), battery over a night.
