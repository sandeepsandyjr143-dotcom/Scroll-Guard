# Family edition: backup and restore

The Personal Edition no longer contains Parental Control. Specifically, it no longer has Firebase, offline Family pairing (Wi-Fi or Bluetooth), Device Admin uninstall protection, or parent policies.

The complete combined implementation is preserved as described below. Each of these points to commit **5cef25c** ("docs(release): authoritative Play release package docs/release 00-30").

| Backup | Location | Verified |
|---|---|---|
| Branch | `family` on the GitHub remote `mine` (`sandeepsandyjr143-dotcom/Scroll-Guard`). Since the 2026-12-30 cleanup it is the only Family ref; the old archive branches and the `minutemine-family-archive-v1` tag pointed at the same commit and were removed. | Pushed |
| Offline bundle | `C:\Users\prabh\Downloads\MinuteMine_Backups\minutemine-family-archive-v1.bundle` (8.6 MB) | SHA-256 `77075af76516006654d75d9ed46d5071fe30f012ca54771a298fbefbf9fa8c55`; a clone from it restored 489 files at 5cef25c, including `parental/` |

## Restore
**From GitHub**
```
git fetch mine
git switch family
```

**From the bundle, without network access**
```
git clone C:\Users\prabh\Downloads\MinuteMine_Backups\minutemine-family-archive-v1.bundle MinuteMine-family
cd MinuteMine-family
git log -1   # must show 5cef25c
```

**Check the bundle before trusting it**
```
git bundle verify minutemine-family-archive-v1.bundle
certutil -hashfile minutemine-family-archive-v1.bundle SHA256
```

## Building the Family edition again
The archived tree uses product flavors (`personal`, `family`) and needs a real `app/google-services.json`. That file is never committed. Its Firebase project, Firestore rules and indexes are in the archived tree (`firebase.json`, `firestore.rules`, `firestore.indexes.json`).

Nothing was deleted from any Firebase project during the conversion.

## What the Personal upgrade does to Family data on a phone
On first launch, `LegacyFamilyCleanup` runs once and only touches this device. It:
- cancels the "managed by MinuteMine Family" notification (ID 7401) and deletes its channel;
- cancels the Family sync workers;
- deletes Family preferences, files, local Firebase caches and keystore keys;
- releases Device Admin or device owner status, if it was granted.

Database migration 6→7 keeps every personal rule, cooldown, task, group and history entry. It removes only `PARENT` rules and state, `PARENTAL_LIMIT` log entries, and the two parental tables. This is covered by `PersonalEditionMigrationTest`.

## Archived documents
The Family-only documents (parental compliance, child privacy, Firebase setup, offline Family setup, account deletion) were removed from `main` and `dev` on 2026-12-30. They are on the `family` branch and in git history; see `docs/history/DOCS_CLEANUP_2026-12-30.md`.
