> **Superseded for the Personal Edition (2026-12-23).** This file describes the combined Personal + Family build. For the Personal Edition use PERSONAL_EDITION_MASTER.md, PLAY_STORE_SUBMISSION.md and OWNER_ACTIONS_REQUIRED.md. Family, Firebase and pairing content here is historical.

# 11 — Play Data safety answers (draft from code)

Also serves as `PLAY_DATA_SAFETY_ANSWERS.md` and `DATA_SAFETY_EVIDENCE.md`. Matrix: `DATA_FLOW_MATRIX.csv` (same folder).

Definitions applied (answer/10787469): **collected** = transmitted off the device by the app; data processed only on device is not declared. Data sent to Firebase is collected even though Firebase is a service provider. Transfer to the paired parent's device is collected; whether it is "shared" is assessed below.

There are two possible builds (03). Answers differ.

## Build P — Personal flavor (recommended first release)

- Does the app collect or share any required user data types? **No.**
- Evidence: Personal flavor manifest has no `INTERNET` permission (`app/src/personal/AndroidManifest.xml`), so nothing can leave the device. Rules, usage, tasks are in Room (`ScrollGuardDatabase`), `allowBackup="false"`.
- Still complete the form; privacy policy URL still required.

## Build A — Combined app (Personal + Family)

Data collected (only when the user enables Family mode; **optional** for the app overall):

| Play data type | Collected | Shared | Purpose | Optional | Ephemeral | Encrypted in transit | Deletion | Evidence |
|---|---|---|---|---|---|---|---|---|
| Personal info › Email address (parent) | Yes (Remote) | No | Account management | Yes | No | Yes (TLS) | Yes | `ParentalAuthManager` (Firebase Auth) |
| Personal info › Name (Google sign-in display name) | Yes, if Google sign-in | No | Account management | Yes | No | Yes | Yes | `play-services-auth`, `ParentalAuthManager` |
| Personal info › User IDs (Firebase UID, anonymous child UID) | Yes | No | App functionality, account management | Yes | No | Yes | Yes | `PairingManager`, Firestore `families/*` |
| App info & performance › — | No | — | — | — | — | — | — | No Crashlytics/Analytics SDK (`app/build.gradle`) |
| App activity › Installed apps (child: launchable app names, package names, 48 px icons) | Yes | Shared with parent? see note | App functionality | Yes | No | Yes (TLS / AES-GCM nearby) | Yes | `SyncEngine.pushCatalogIfChanged`, `IconCodec` |
| App activity › App interactions (child: minutes used per restricted app per day, 7 days) | Yes | see note | App functionality | Yes | No | Yes | Yes | `SyncEngine.pushStatus` |
| App activity › Other actions (extra-time requests) | Yes | see note | App functionality | Yes | No | Yes | Yes (deleted when answered/unpaired) | `BlockActivity` request flow |
| Device or other IDs | **No** | — | — | — | — | — | — | AD_ID removed in manifest; no IMEI/serial/MAC read |
| Location, Contacts, Messages, Photos, Audio, Files, Calendar, Financial, Health, Web history | No | — | — | — | — | — | — | No such permissions or APIs |

Note on "shared": the child's data goes to the parent account the child device was paired with. Google treats transfers initiated by the user to a specific recipient as not "sharing" in many cases, but monitoring by a third party (parent) may be read as sharing. **Recommended conservative answer: declare Installed apps and App interactions as collected; mark not shared, with the Family explanation in the privacy policy; have legal review confirm.** (LEGAL_REVIEW item L3.)

Security practices:
- Data encrypted in transit: **Yes** (Firestore TLS; Nearby AES-256-GCM).
- Users can request deletion: **Yes** (in-app Delete My Account; `website/delete-account/`).
- Committed to Families policy: only if the target audience includes children (13).
- Independent security review: **No**.

Do not answer "No data collected" for Build A.
