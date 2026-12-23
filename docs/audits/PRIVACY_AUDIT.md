# Privacy audit: Personal Edition

Scope: branch `feature/minutemine-personal-sleep`. This is a source audit. The release artifact itself still needs `aapt dump permissions` and an SDK inspection before any "no data collected" claim goes in the listing.

| Check | Result | Evidence |
|---|---|---|
| Network access | No `INTERNET` or `ACCESS_NETWORK_STATE` in the merged manifest (explicit `tools:node="remove"`) | `ManifestPermissionsTest` |
| SDKs that transmit data | None. Firebase, Google Sign-In and zxing were removed from Gradle | app/build.gradle |
| Advertising ID | Removed (`AD_ID`, `ACCESS_ADSERVICES_AD_ID` set to `tools:node="remove"`) | manifest |
| Accessibility use | Reads the foreground package name and window bounds only. No text, keystrokes or screenshots. No actions in other apps | BlockerAccessibilityService; `accessibility_description` |
| Messages, contacts, SMS, call logs, microphone, location, camera | No permissions requested | manifest |
| Default dialer and SMS app (Sleep essentials) | Read through `TelecomManager` and `Telephony.Sms.getDefaultSmsPackage`, which need no permission | SleepModeController |
| Local data | Rules, usage, Sleep nights and reports, tasks, the optional promise. Backup is disabled (`allowBackup=false`) | manifest |
| Deletion | Settings › Clear local data: Room, timer, challenge, Sleep report history, notification, One More Minute and reopen state. A running Sleep night is kept so clearing can't hand out a fresh allowance | SettingsActivity |
| Notifications | Lock-screen visibility PRIVATE. The promise is never shown in notifications | TaskNotifier, InformationalNotifier |
| Challenge screens | FLAG_SECURE on PinActivity only, not app-wide | PinActivity |
| Logs | No usage, app names or task text in diagnostics. The About screen shows sanitized versions only | SettingsActivity.setupAbout |
| Family remnants | User-visible strings that claimed parent pairing or data sharing were rewritten; 254 unreferenced strings were removed | strings.xml |
| Encryption claims | None made. Nothing is transmitted | — |
