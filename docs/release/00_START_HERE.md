> **Superseded for the Personal Edition (2026-12-23).** This file describes the combined Personal + Family build. For the Personal Edition use PERSONAL_EDITION_MASTER.md, PLAY_STORE_SUBMISSION.md and OWNER_ACTIONS_REQUIRED.md. Family, Firebase and pairing content here is historical.

# 00 — Start here: MinuteMine release package

Branch `release/mm-rc1` on remote `mine` (no force-push; main untouched). Commit: see `git log -1 release/mm-rc1`.

Simple guide (English + తెలుగు): [OWNER_GUIDE_EN_TE.html](OWNER_GUIDE_EN_TE.html). Your to-do list: [29_OWNER_ACTIONS_REQUIRED.md](29_OWNER_ACTIONS_REQUIRED.md). Verdict: [30_FINAL_GO_NO_GO.md](30_FINAL_GO_NO_GO.md).

| File | Contents (and brief names it covers) |
|---|---|
| 01 Release readiness | summary |
| 02 Production checklist | tick list |
| 03 Architecture | DISTRIBUTION_ARCHITECTURE |
| 04 Policy source register | POLICY_SOURCE_REGISTER |
| 05 Security audit | SECURITY_HARDENING_REPORT, RELEASE_CONFIGURATION_AUDIT, DEPENDENCY_INVENTORY |
| 06 Permission matrix | PERMISSION_JUSTIFICATION_MATRIX, PLAY_PERMISSION_DECLARATIONS, MERGED_MANIFEST_AUDIT |
| 07 Accessibility declaration | ACCESSIBILITY_DECLARATION, _DISCLOSURE_COPY, _VIDEO_SCRIPT, _USE_CASE_EVIDENCE |
| 08 Parental control compliance | PARENTAL_MONITORING_COMPLIANCE, UNINSTALL_PROTECTION_LIMITATIONS, CHILD_DEVICE_DISCLOSURE |
| 09 / 10 Privacy, terms | → `website/` |
| 11 Data safety + DATA_FLOW_MATRIX.csv | PLAY_DATA_SAFETY_ANSWERS, DATA_SAFETY_EVIDENCE |
| 12 Account deletion | ACCOUNT_DELETION_AUDIT, DATA_DELETION_WORKFLOW, DELETION_WEBSITE_SETUP |
| 13 Child privacy | TARGET_AUDIENCE_ASSESSMENT, FAMILIES_POLICY_REVIEW, CHILD_PRIVACY_REVIEW, LEGAL_REVIEW_REQUIRED |
| 14 Firebase | FIREBASE_RELEASE_AUDIT, NETWORK_BEHAVIOUR_REPORT, SDK_DATA_INVENTORY, FAMILY_DATA_RETENTION, ENCRYPTION_DISCLOSURE |
| 15 Offline family | Nearby setup |
| 16 Battery | BATTERY_PERFORMANCE_REPORT, FOREGROUND_SERVICE_DECLARATION, _VIDEO_SCRIPT |
| 17 Test report | results with PASS/FAIL/BLOCKED/NOT TESTED |
| 18 Signing · 19 AAB · 20 Play Console · 21 Listing · 22 Reviewer · 23 Closed testing · 24 Production access · 25 Rollback · 26 Cost · 27 Limitations · 28 Rejection prevention · 29 Owner actions · 30 Go/no-go | |

Task reminders (brief §12, TASK_NOTIFICATION_COMPLIANCE / EXACT_ALARM_JUSTIFICATION / FULL_SCREEN_INTENT_ELIGIBILITY): exact alarms via user-granted `SCHEDULE_EXACT_ALARM` with inexact fallback; full-screen intent only with the user's grant (not an alarm/calling app), heads-up otherwise; tap always opens the reminder screen; no overlay or Accessibility used to force reminders (04 row 16, 06, 27 #2).

Superseded: `docs/compliance/*` and `public/*` (ScrollGuard-era drafts) — kept for history; `docs/release/` and `website/` are authoritative.
