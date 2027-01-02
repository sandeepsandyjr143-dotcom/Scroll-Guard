# MinuteMine

MinuteMine is an offline Android app by Sahix that helps you spend less time in the apps you
choose. It has no account, no ads, no analytics and no `INTERNET` permission.

- Application ID: `com.sahix.minutemine` (Kotlin namespace `com.scrollguard`)
- Version 1.0 (versionCode 1). minSdk 26, targetSdk 36.
- Not yet published on Google Play. Status and open items: [docs/release/MINUTEMINE_FINAL_RELEASE_AUDIT.md](docs/release/MINUTEMINE_FINAL_RELEASE_AUDIT.md)

## Features
- **App limits:** a daily allowance or a usage timer with a cooldown, set per app.
- **Focus sessions:** chosen apps stay blocked until the session ends.
- **Tasks and reminders:** normal notification reminders, or attention reminders that show a
  reminder screen when Android allows it.
- **Sleep Mode:** bedtime and wake time, allowed apps, optional free minutes and a morning summary.
- **Commitment check (optional):** a few short questions before you weaken your own limits.
- **Insights:** real usage of your limited apps (today, 7 and 30 days, from Android's usage data) and time spent in Focus lock. MinuteMine does not claim that time was "saved".
- **Privacy centre:** delete all app data from Settings. Android's Clear storage and uninstall
  also work.

The phone, emergency, Settings and home-screen apps are never blocked.

## Build and test
You need JDK 17 and the Android SDK (API 36).
```
./gradlew assembleDebug                                   # debug APK
./gradlew testDebugUnitTest                               # unit tests
./gradlew --offline --continue clean testDebugUnitTest testReleaseUnitTest lintDebug lintRelease assembleDebug assembleRelease bundleRelease
```
The last command is the full gate (about an hour). Run it before anything is merged into `dev`
or released. Outputs are in `app/build/outputs/`.

## Release signing
Release builds are unsigned unless signing values are provided, so a fresh clone builds without
any secrets.
- Local builds: copy `keystore.properties.sample` to `keystore.properties` (git-ignored) and fill it in.
- CI: set the `SCROLLGUARD_RELEASE_STORE_FILE`, `SCROLLGUARD_RELEASE_STORE_PASSWORD`,
  `SCROLLGUARD_RELEASE_KEY_ALIAS` and `SCROLLGUARD_RELEASE_KEY_PASSWORD` environment variables.

Create the upload key once and keep it, and its passwords, out of git:
```
keytool -genkeypair -v -keystore minutemine-upload.jks -alias upload -keyalg RSA -keysize 4096 -validity 10000
```
Use Play App Signing, so Google holds the app signing key and you upload with the upload key.
Play Console steps: [docs/release/PLAY_CONSOLE_SUBMISSION_GUIDE.md](docs/release/PLAY_CONSOLE_SUBMISSION_GUIDE.md).

## Reliability notes
Blocking depends on the Accessibility service and the Focus timer runs as a foreground service.
Some phone makers stop background apps aggressively, which can stop either one. The in-app setup
guide gives the battery and autostart steps for Xiaomi / Redmi / POCO, OnePlus, OPPO / Realme,
Samsung, Motorola and Vivo / iQOO phones. Menu names change between OS versions.
- If Android or the user turns off the Accessibility service, MinuteMine shows a high-priority
  notification instead of silently not blocking.
- After a reboot or an app update, the timer restarts on its own (`BootReceiver`,
  `MY_PACKAGE_REPLACED`).
- No device setting is claimed as set unless the app can read it.

## Repository layout
| Path | What it is |
|---|---|
| `app/` | The Android app. Room schemas are in `app/schemas/`. |
| `docs/website/` | Public pages: privacy policy, terms, support and data deletion (Vercel). |
| `docs/` | Current documentation. Start at [docs/README.md](docs/README.md). |
| `scripts/` | Tools for the commitment-message library. |
| `release-assets/` | Play Store icon and feature graphic. |
| `AGENTS.md` | Branch rules and working rules for AI agents and contributors. |

## Branches
`main` is production, `dev` is integration, each agent works on `agent/<name>`, and `family` is an
archive that is never merged. Full rules: [AGENTS.md](AGENTS.md).

## Public pages
- Website: https://minutemine.sahix.in/
- Privacy policy: https://minutemine.sahix.in/privacy
- Data deletion: https://minutemine.sahix.in/data-deletion
- Terms: https://minutemine.sahix.in/terms
- Support: https://minutemine.sahix.in/support

The old `/minutemine/...` paths (and `sahix-minutemine.vercel.app/minutemine/...`) redirect permanently to these.
- Contact: info@sahix.in

## License
This project is provided as-is for personal use.
