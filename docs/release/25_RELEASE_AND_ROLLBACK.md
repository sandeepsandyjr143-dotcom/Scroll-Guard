# 25 — Release and rollback

- Tracks: Internal → Closed (≥12 testers × 14 days for new personal accounts) → Production staged rollout 10 % → 50 % → 100 % over ≥1 week, watching Android vitals (crash rate < 1.09 %, ANR < 0.47 % bad-behaviour thresholds — verify current values in Console).
- Managed publishing: turn on so approved releases go live only when you click Publish.
- Rollback: Play cannot downgrade versionCode. Halt the staged rollout, fix forward with a higher versionCode. Keep the previous AAB and mapping file.
- Database: Room migrations are additive and tested (v2→v6); never ship a destructive migration.
