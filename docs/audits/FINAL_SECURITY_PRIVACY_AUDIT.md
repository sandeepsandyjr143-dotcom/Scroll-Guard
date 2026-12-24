# Final security and privacy audit (2026-12-24)

## Permissions (source manifest, `app/src/main/AndroidManifest.xml`)

| Permission | Purpose | Play note |
|---|---|---|
| FOREGROUND_SERVICE, FOREGROUND_SERVICE_SPECIAL_USE | Focus session timer | Special-use FGS needs a Play Console declaration |
| RECEIVE_BOOT_COMPLETED | Re-arm task and bedtime alarms | — |
| SCHEDULE_EXACT_ALARM | Task reminders at the chosen minute | User-granted on Android 14+; the app falls back when it is denied |
| POST_NOTIFICATIONS | Reminders and alerts | Asked at most once |
| VIBRATE | Bounded haptics | — |
| USE_FULL_SCREEN_INTENT | Attention reminders | **Play revokes this for non-calling, non-alarm apps (Android 14+).** Owner decision |
| PACKAGE_USAGE_STATS | Screen-time totals (Android usage data) | Special access, user-granted |
| INTERNET, ACCESS_NETWORK_STATE, AD_ID, ACCESS_ADSERVICES_AD_ID | — | **Removed** with `tools:node="remove"` |

The new HOME `<queries>` entry gives package visibility for launchers only. It is not QUERY_ALL_PACKAGES.

The **merged release manifest** must be re-inspected after the gate build. The result goes in `FINAL_REGRESSION_TEST_RESULTS.md`.

## Data

- No network permission, and no Firebase in code, Gradle or CI. The Firestore job and the `google-services.json` steps were removed from `.github/workflows/android-ci.yml`.
- Accessibility reads only window bounds, types and package names (root `packageName`). It does not read text, messages, passwords, keystrokes or screenshots. `WindowIdentity` stores package names in memory only, keyed by window id, and discards them when the window goes.
- Deletion has one implementation: `data/LocalDataEraser`. It covers HISTORY (block and usage tables, the usage-history store, the Sleep report, reopen episodes) and ALL. Partial failure is reported to the user.
- `LegacyFamilyCleanup` records each step and marks itself done only when all six have verifiably succeeded. Failed steps are retried at the next start. During the work, a test run under Robolectric showed that the `work` step had been silently failing and was hidden by the old blanket catch. On a device, WorkManager is initialized by androidx.startup.
- FLAG_SECURE is set on the commitment challenge only (`PinActivity`, before `super.onCreate`). No other screen sets it.
- Logs: `SG-WIN`, `SG-WINRAW` and `SG-LAT` (package names and bounds) are written on debuggable builds only.

## Not claimed

- No claim of zero data collection until the signed release AAB has been inspected on Play (pre-launch report).
- No claim of E2EE (no data leaves the device).
- The privacy website still has to be updated to the offline Personal app by the owner. Its URL is **not verified live**.
