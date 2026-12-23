# 12 — Account deletion

Covers `ACCOUNT_DELETION_AUDIT.md`, `DATA_DELETION_WORKFLOW.md`, `DELETION_WEBSITE_SETUP.md`.

Applies to the combined build only (Personal build has no accounts).

## In-app (verified in code)
Family screen > **Delete My Account** (dashboard and sign-in/pairing screens) → confirmation → re-authentication (password or Google) → `PairingManager.unpair` for every family the parent owns (config, apps, status, catalog, icons, requests, pairing codes, family doc) → only if all succeed, `FirebaseAuth.currentUser.delete()`. Any failure shows "change not saved" and deletes nothing further; retry is safe. Success is shown only after completion.

## Web route
`website/delete-account/index.html`: names MinuteMine, in-app steps, email request from the account address, verification by sender address, what is deleted/retained, timeframe (aim 30 days), child-device and Nearby implications, unpair vs delete. Must be hosted at a stable HTTPS URL and entered in Play Console > App content > Data deletion.

## Gaps / owner actions
- The support address `scrollguardd@gmail.com` is the historical ScrollGuard address; confirm it is monitored and acceptable for MinuteMine (29).
- A manual email process needs the owner to perform deletion with Firebase console access; document an internal runbook: verify sender = account email → delete family docs → delete Auth user → reply.
- Not device-tested this session.
