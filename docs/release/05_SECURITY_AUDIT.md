# 05 — Security hardening report

Covers `SECURITY_HARDENING_REPORT.md`, `RELEASE_CONFIGURATION_AUDIT.md`, `DEPENDENCY_INVENTORY.md`. Defensive code review of the owned app only; no external testing performed.

| Check | Result | Evidence |
|---|---|---|
| Release not debuggable | PASS | `release` build type has no `debuggable true`; minify + shrinkResources on (`app/build.gradle`) |
| Secrets in repo | PASS | `git ls-files` shows only `google-services.json.sample`; `.gitignore` covers `google-services.json`, `keystore.properties`, `*.jks`, `*.keystore` |
| Hardcoded passwords/keys | PASS | regex scan of `app/src/main/java` found none |
| Exported components | PASS | Exported: launcher `MainActivity`; `BlockerAccessibilityService` (guarded by `BIND_ACCESSIBILITY_SERVICE`); `AdminReceiver` (guarded by `BIND_DEVICE_ADMIN`, removed in Personal flavor). All task/boot receivers `exported=false`; internal broadcasts `RECEIVER_NOT_EXPORTED` |
| PendingIntent mutability | PASS | All `PendingIntent.get*` calls use `FLAG_IMMUTABLE` (AccessibilityHealthAlert, ChildMonitoringNotice, TaskAlarmScheduler, TaskNotifier, TimerService) |
| Deep links | PASS | No `<data>` intent filters; `minutemine://task/...` URIs are only used internally to make PendingIntents distinct |
| Backup / device transfer | PASS | `allowBackup="false"` |
| Sensitive logging | FIXED | R8 now strips `Log.v/d/i` in release (`proguard-rules.pro`) |
| Screen capture of verification | FIXED | `PinActivity` FLAG_SECURE before first frame |
| Firebase authorisation | Reviewed, not re-tested this session | `firestore.rules`: family-member reads, parent-only policy writes with `validAppPolicy`, child-only status writes with 8-day history cap; emulator suite in `firestore-tests/` (not run this session) |
| Parent operations atomic | PASS (unit tests) | WriteBatch/transactions in `SyncEngine` (version bump with every policy write; time grants in one transaction) |
| Local deletion | PASS | Settings > Clear local data (refused while committed rules exist); uninstall removes all |
| Nearby crypto | Reviewed | HKDF-SHA256 session keys, AES-256-GCM, counter nonces, direction tags (`NearbyCrypto`); unit-tested (`NearbyCryptoTest`) |
| Firebase Auth deletion order | PASS (code) | family data deleted before `user.delete()`; failure aborts, no false success (`ParentalControlActivity.performDeleteAccount`) |

## Dependencies (direct)

AGP 8.2.2 · Kotlin 1.9.22 · AndroidX core 1.13.1, appcompat 1.7.0, material 1.12.0, constraintlayout 2.1.4, recyclerview 1.3.2, lifecycle 2.8.7, room 2.6.1, work 2.9.1 · Lottie 6.4.0 · MPAndroidChart 3.1.0 (JitPack) · Firebase BoM 33.2.0 (`firebase-auth-ktx`, `firebase-firestore-ktx`) · play-services-auth 21.2.0 · zxing core 3.5.3, zxing-android-embedded 4.3.0 · google-services plugin 4.4.2.

Findings:
- `*-ktx` Firebase artifacts are deprecated in recent BoMs (KTX APIs moved into the main modules). BoM 33.2.0 still provides them. Migration to `firebase-auth`/`firebase-firestore` is recommended in a later release with a full regression pass (not done: offline build environment, no dependency download).
- AGP 8.2.2 officially predates compileSdk 36; the build succeeds. Upgrade AGP/Kotlin in a dedicated change.
- `play-services-auth` GoogleSignIn APIs are deprecated in favour of Credential Manager; still functional.
