# 03 — Architecture and distribution decision

Also serves as `DISTRIBUTION_ARCHITECTURE.md` (brief §7).

## Current product (release/mm-rc1)

One APK/AAB, `applicationId com.scrollguard`, name MinuteMine, versionCode 1.

| Layer | Implementation |
|---|---|
| Enforcement | `BlockerAccessibilityService` (window package + bounds only) → `WindowPlanner` → `EnforcementCoordinator` → `PolicyResolver` (personal rules, focus session, parent rules, parent daily limit; union, highest-precedence reason) |
| Accounting | `ForegroundAccountant` (screen-on, unlocked, foreground only); persisted to Room every ≤15 s and on transitions |
| Personal | Room (`ScrollGuardDatabase` v6), local only |
| Family transport-neutral policy | `PolicySnapshot` → `PolicyApplier` (one Room transaction, version gate, idempotent) |
| Remote Family | Firebase Auth + Firestore, lazily initialised by `FirebaseGate` (FirebaseInitProvider removed) |
| Nearby Family | LAN (NSD/mDNS + TCP; also works on a hotspot without internet) and Bluetooth Classic RFCOMM; AES-256-GCM with HKDF session keys from the pairing secret (`NearbyCrypto`) |
| Hybrid | `RoutePlanner` prefers local; Firebase only when parent authorised remote fallback (`FirebaseGate.remoteAllowed`) |
| Tasks | Room + AlarmManager exact alarms (when granted) + notifications; full-screen intent only with user grant |

Not implemented (enum values only): Wi-Fi Direct and BLE transports. Do not advertise them.

## Distribution decision (Google Play monitoring policy)

Policy facts (04 rows 5, 6): an app that monitors another person must declare `isMonitoringTool`; the `child_monitoring` exception applies only to apps **"exclusively designed and marketed for parents to monitor their children"**; such apps need a persistent notification and listing disclosure; device admin must not be used to block uninstallation.

MinuteMine Family shares a child's restricted-app usage with a parent → it is monitoring. MinuteMine is also marketed for personal self-control → not "exclusively" parental.

| Option | Policy eligibility | Package IDs / upgrade | UX | Data disclosure | SDK isolation | Firebase cost | Maintenance | Verdict |
|---|---|---|---|---|---|---|---|---|
| A Combined app (today) | **Unresolved**: monitoring exception requires exclusive parental design/marketing | keeps `com.scrollguard` | one app | complex: Personal + monitoring in one listing | Firebase shipped to everyone (lazy) | as estimated in 26 | lowest | Possible rejection; reviewer judgement |
| B Personal app + separate Family app | Personal: no monitoring flag. Family: eligible for `child_monitoring` | `com.scrollguard` (Personal) + new ID for Family (new listing) | two installs for families | simple per app | Personal can drop Firebase entirely | same | medium (shared modules) | **Recommended end state** |
| C Personal, Parent, Child apps | Strongest separation | three IDs | most friction | simplest per app | best | same | highest | Over-engineered for 10k users |
| D Personal-only first release, Family later | Personal release has no monitoring | `com.scrollguard` Personal now; Family via B later | Family users wait | simplest | best | none at launch | low now | **Recommended first step** |

### Recommendation

1. Ship **Option D first**: a personal build of `com.scrollguard` without Family entry points, Firebase, camera/Bluetooth/Wi-Fi permissions or `isMonitoringTool`. This is the lowest-risk route to an approved listing.
2. Release Family as **Option B** (separate, exclusively parental app with `child_monitoring`) once its device matrix passes.

Owner decision required (29). Until then the RC is built as Option A with honest declarations (`child_monitoring`, persistent child notice, listing disclosure) so nothing is hidden from reviewers.

### Engineering work for D/B (not done in this RC)

- Gradle product flavors `personal` / `family` with flavor-specific manifests and dependency sets (`familyImplementation` Firebase, zxing).
- Move `parental/`, `nearby/`, `reporting/` and family UI behind a `family` source set; Personal navigation without the Family tab.
- Estimated 2–4 engineering days plus a full regression pass. Room schema and data are unaffected; the Personal flavor keeps `com.scrollguard`, so existing installs upgrade in place.
- No remote switch: features are compiled in or out, never activated after review.
