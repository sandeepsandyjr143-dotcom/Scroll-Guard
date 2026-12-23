# 26 — Firebase infrastructure cost estimate (Remote Family only)

Personal and Nearby users generate **zero** Firebase traffic (FirebaseGate; Personal flavor has no INTERNET permission).

**Prices and quotas were not fetched in this session.** Figures below use the commonly published Firestore free quota (50,000 reads, 20,000 writes, 20,000 deletes per day; 1 GiB stored) and approximate pay-as-you-go prices (~US$0.06 per 100k reads, ~US$0.18 per 100k writes). Verify on https://firebase.google.com/pricing and https://cloud.google.com/firestore/pricing for the chosen region before relying on them. Billing must stay disabled until the owner decides.

## Per-family daily model (from code)

| Operation | Source | Assumption | Writes/day | Reads/day |
|---|---|---|---|---|
| Child status push while restricted apps are used | `ChildStatusReporter` ≤1/min | 2 h restricted use | ≤120 | — |
| Status heartbeat | `SyncEngine.pushStatus` hourly when unchanged | 24 | 24 | — |
| Urgent pushes (policy applied, exhaustion, service health) | `ChildStatusReporter` | 10 | 10 | — |
| Parent rule edits | `writeAppPolicies` (one batch = app docs + config) | 5 edits × 2 docs | 10 | — |
| Child config pull per edit | `pullConfig` (config + apps docs) | 5 × (1 + 10 apps) | — | 55 |
| Parent dashboard listeners | status/config/apps snapshot listeners while open | 150 changes seen | — | 150 |
| SyncWorker every 15 min (pull) | `SyncWorker` | 96 × 11 docs (cache-served when unchanged is not guaranteed) | — | ≤1,056 |
| Catalog | `pushCatalogIfChanged` | rare | ~1 | — |
| **Total (upper bound)** | | | **≈165** | **≈1,260** |

The SyncWorker pull is the dominant read cost. A pull could first read only `config/current` and skip the apps subcollection when `configVersion` is unchanged (cuts it to ~96 reads/day). **Recommended optimisation before 1,000 families** (not done in this RC).

## Scaled (upper bound, before the optimisation)

| Families | Writes/day | Reads/day | Within free quota? | Approx. monthly cost if over |
|---|---|---|---|---|
| 100 | 16,500 | 126,000 | Writes yes; **reads no** | reads ≈ US$1.4 |
| 1,000 | 165,000 | 1.26 M | No | ≈ US$8 writes + ≈ US$22 reads ≈ US$30 |
| 10,000 | 1.65 M | 12.6 M | No | ≈ US$89 + ≈ US$226 ≈ US$315 |

With the pull optimisation reads drop ~85 % (10,000 families ≈ US$90–120/month total). Storage is small (status + 7-day history + catalog with 48 px icons ≈ 50–150 KB per family → 10,000 families ≈ 1.5 GB).

Authentication: email/Google/anonymous sign-ins are free at this scale (verify current Identity Platform terms).

Not "free": above ~100 active Remote families the Spark plan's daily quota will be exceeded on reads and the app will receive quota errors until billing is enabled. This is an owner decision (29).
