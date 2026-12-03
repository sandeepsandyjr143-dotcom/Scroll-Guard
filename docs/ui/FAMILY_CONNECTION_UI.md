# MinuteMine Family Connection UI

- **Current Implemented Backend:** Firebase Auth (Email/Password, Google Sign-In, Child Anonymous) + Cloud Firestore (`ParentalControlActivity.kt`, `PairingManager.kt`, `SyncEngine.kt`, `AppIconLoader.kt`).
- **Offline Local Family Migration Status:** `docs/agent-coordination/OFFLINE_FAMILY_CONTRACTS.md` is **not yet published** by Core. Per coordination rules, existing Firebase Parent/Child flows, QR pairing, manual code pairing, Family Hub, child app picker (`AppIconLoader`), and time-request approvals are preserved intact until Core publishes the offline transport contracts.
- **Icons:** `ParentalPickerAdapter` and `ParentalAppAdapter` bind `AppIconLoader.bind(ivAppIcon, tvMonogram, familyId, packageName, label)` with recycling-safe `icon.tag == packageName` checks.
