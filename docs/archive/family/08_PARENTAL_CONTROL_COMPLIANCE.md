# 08 — Parental monitoring compliance

Covers `PARENTAL_MONITORING_COMPLIANCE.md`, `UNINSTALL_PROTECTION_LIMITATIONS.md`, `CHILD_DEVICE_DISCLOSURE.md`.

| Requirement (answer/9888380, 12955211) | Status | Evidence |
|---|---|---|
| Declare `isMonitoringTool` in every version code | Done (combined build) | `AndroidManifest.xml` `child_monitoring`; personal flavor removes it |
| Exclusively designed/marketed for parents monitoring children | **Not met by combined build** | Personal features in same app → see 03 |
| Persistent notification while running | Done (child devices) | `parental/ChildMonitoringNotice.kt`, re-posted on service connect and unlock; needs POST_NOTIFICATIONS |
| Not hidden; normal name and icon | Met | Launcher activity unchanged; no icon hiding code |
| Disclose monitoring in store description | Drafted | 21 combined section |
| No spouse/adult monitoring | Terms §2, website parental page | `website/terms/` |
| Authorised parent association | Pairing by one-time code/QR on both devices, parent account (Remote) or in-person pairing secret (Nearby) | `PairingManager`, `NearbyFamily` |
| Minimal child data | Only restricted-app minutes, launchable app list, protection state | 11 |

## Child-device disclosure

- Persistent notification: "This phone is managed by MinuteMine Family — Your parent or guardian can set limits for chosen apps and see how long those apps were used. MinuteMine does not read messages, passwords or screen content."
- Accessibility disclosure Family line (07).
- Gap: without notification permission (Android 13+ denied) the notice cannot be shown; the in-app Family screen still shows paired state. Recommend requesting POST_NOTIFICATIONS during child pairing (not done in this RC).

## Uninstall protection — limitations and policy conflict

- Mechanism: optional Device Admin with **no** `uses-policies` (`res/xml/device_admin_rules.xml`). Android then requires deactivating the admin before uninstall. Personal users can turn it off in-app (`MainActivity.onStrictModeToggled`); a paired child cannot from the app, but can in Android Settings (reported to the parent as tampering).
- MinuteMine never uses Accessibility to block Settings or uninstall.
- It is **not** absolute: force-stop, Safe Mode, disabling the admin in Settings, ADB, factory reset all remain possible.
- Policy text: "Don't use device admin features to block uninstallation" (Malware page). This feature therefore carries **material rejection risk**. Recommendation: remove the Device Admin receiver from Play builds (keep for sideloaded/enterprise only) unless the owner accepts the risk. Owner decision in 29.
