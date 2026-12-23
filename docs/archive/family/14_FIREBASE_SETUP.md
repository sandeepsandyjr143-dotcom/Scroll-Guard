# 14 — Firebase (Remote Family) release audit

Covers `FIREBASE_RELEASE_AUDIT.md`, `NETWORK_BEHAVIOUR_REPORT.md`, `SDK_DATA_INVENTORY.md`, `FAMILY_DATA_RETENTION.md`, `ENCRYPTION_DISCLOSURE.md`.

- SDKs: Firebase Auth, Firestore, play-services-auth. **No** Analytics, Crashlytics, Messaging, Remote Config, App Check. `firebase_analytics_collection_enabled=false` and AD_ID removed.
- Initialisation: `FirebaseInitProvider` removed; `FirebaseGate` creates the app only on a Remote/authorised Hybrid path; unit test `FirebaseGateTest` asserts no init at app start. Personal flavor has no INTERNET permission.
- Nearby-only never touches Firebase: `FirebaseGate.remoteAllowed` checked in SyncWorker and ChildStatusReporter.
- Network observation: **NOT performed** this session (no proxy/PCAP). Recommended: fresh install of each flavor with `adb shell dumpsys netstats detail` before/after Personal use, expecting 0 bytes for uid in Personal.
- Rules: `firestore.rules` in repo; **not deployed** (owner approval required). Emulator tests in `firestore-tests/` not run this session.
- Retention: status doc keeps today + ≤7 finished days (rules cap 8); no Firestore TTL policy configured; trimming happens on the next child push; deleted on unpair/account deletion.
- Encryption: TLS in transit; Google encrypts at rest. **Not end-to-end encrypted** in Remote mode. Nearby links: AES-256-GCM between the two devices.
- Cost: 26.

Setup steps (owner): create Firebase project, add Android app `com.scrollguard` with release SHA-1/SHA-256 (from Play App Signing), enable Email/Password, Google and Anonymous providers, download `google-services.json` into `app/` (gitignored), deploy rules only after review: `firebase deploy --only firestore:rules`.
