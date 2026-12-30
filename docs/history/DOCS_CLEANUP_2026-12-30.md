# Documentation cleanup record (2026-12-30)

On 2026-12-30, 130 out-of-date files were removed from `dev` and `main`: 129 documents under `docs/`,
plus `IMPLEMENTATION_PLAN.md` at the repo root. Most described the old ScrollGuard app, Family Mode,
Firebase or earlier release drafts. They contradicted the current app and misled both readers and
AI agents. Each one was replaced by a current document, or described features that no longer exist.

Other changes on the same day:
- The old root `website/` folder (ScrollGuard-era pages, including a Family features page) was
  removed. The live site moved from `docs/website/` to `website/`.
- `docs/agent-coordination/BRANCH_WORKFLOW.md` became `AGENTS.md` at the repo root.
- The two Sleep UI contracts moved from `docs/agent-coordination/` to `docs/architecture/`.
- The branch cleanup record moved to `docs/history/`.

Nothing is lost. Every removed file is in commit `27e5660` (on GitHub and in the offline bundles).
The Family documents are also on the `family` branch.

Read one without restoring it:
```
git show 27e5660:docs/release/30_FINAL_GO_NO_GO.md
```
Restore one into the working tree:
```
git checkout 27e5660 -- docs/release/30_FINAL_GO_NO_GO.md
```

## Removed files
- `docs/GOOGLE_PLAY_DATA_SAFETY.md`
- `docs/GOOGLE_PLAY_TARGET_AUDIENCE.md`
- `docs/PRIVACY_POLICY_REQUIREMENTS.md`
- `docs/README.md`
- `docs/agent-coordination/ANTIGRAVITY_FINAL_UI_TASKS.md`
- `docs/agent-coordination/ANTIGRAVITY_UI_COMPLETION_REPORT.md`
- `docs/agent-coordination/BRANCH_WORKFLOW.md`
- `docs/agent-coordination/CODEX_HANDOFF_2026-12-02.md`
- `docs/agent-coordination/CODEX_TASKS_ONBOARDING_CONTRACT.md`
- `docs/agent-coordination/CORE_API_CONTRACT.md`
- `docs/agent-coordination/CORE_HANDOFF.md`
- `docs/agent-coordination/DEC04_CORE_CONTRACTS.md`
- `docs/agent-coordination/DEC22_CORE_CONTRACT.md`
- `docs/agent-coordination/FINAL_UI_COMPLETION_REPORT.md`
- `docs/agent-coordination/HARDENING_CONTRACTS.md`
- `docs/agent-coordination/INTEGRATION_STATUS.md`
- `docs/agent-coordination/OFFLINE_FAMILY_CONTRACTS.md`
- `docs/agent-coordination/PERSONAL_1_0_COORDINATION.md`
- `docs/agent-coordination/UI_COORDINATION_LOG.md`
- `docs/agent-coordination/UI_HANDOFF.md`
- `docs/agent-coordination/UI_HANDOFF_ANTIGRAVITY.md`
- `docs/archive/family/08_PARENTAL_CONTROL_COMPLIANCE.md`
- `docs/archive/family/12_ACCOUNT_DELETION.md`
- `docs/archive/family/13_CHILD_PRIVACY.md`
- `docs/archive/family/14_FIREBASE_SETUP.md`
- `docs/archive/family/15_OFFLINE_FAMILY_SETUP.md`
- `docs/archive/family/26_INFRASTRUCTURE_COST.md`
- `docs/archive/family/README.md`
- `docs/audits/BATTERY_PERFORMANCE.md`
- `docs/audits/FINAL_BATTERY_PERFORMANCE.md`
- `docs/audits/FINAL_BLOCKING_ENGINE_AUDIT.md`
- `docs/audits/FINAL_DEVICE_BUG_ANALYSIS.md`
- `docs/audits/FINAL_NOTIFICATION_AUDIT.md`
- `docs/audits/FINAL_REGRESSION_TEST_RESULTS.md`
- `docs/audits/FINAL_SECURITY_PRIVACY_AUDIT.md`
- `docs/audits/FINAL_SLEEP_MODE_AUDIT.md`
- `docs/audits/PERSONAL_UI_VALIDATION.md`
- `docs/audits/PRIVACY_AUDIT.md`
- `docs/audits/REGRESSION_RESULTS.md`
- `docs/audits/prompts/AUDIT_PROMPT.md`
- `docs/audits/prompts/ORGANIZE_PROMPT.md`
- `docs/audits/prompts/PLAY_PRIVACY_LEGAL_AUDIT_PROMPT.md`
- `docs/audits/prompts/PRODUCTION_CHECK_PROMPT.md`
- `docs/audits/prompts/SOAK_TEST_PROMPT.md`
- `docs/audits/prompts/TIME_LOGIC_AND_LOCKING_VALIDATION_PROMPT.md`
- `docs/audits/prompts/UI_UX_AUDIT_PROMPT.md`
- `docs/audits/prompts/USAGE_BASED_TIMER_CYCLE_PROMPT.md`
- `docs/audits/prompts/legal.txt`
- `docs/audits/reports/ACCESSIBILITY_RESTRICTED_SETTINGS_REPORT.md`
- `docs/audits/reports/AUDIT_PROGRESS.md`
- `docs/audits/reports/AUDIT_REPORT.md`
- `docs/audits/reports/BATTERY_OPTIMIZATION_REPORT.md`
- `docs/audits/reports/DEC04_CODEX_FEATURE_VALIDATION.md`
- `docs/audits/reports/DEC04_CORE_VALIDATION.md`
- `docs/audits/reports/DEC22_FINAL_VALIDATION.md`
- `docs/audits/reports/MASTER_HARDENING_PROGRESS.md`
- `docs/audits/reports/MASTER_HARDENING_REPORT.md`
- `docs/audits/reports/MINUTEMINE_FINAL_VALIDATION.md`
- `docs/audits/reports/PRODUCTION_CHECK_PROGRESS.md`
- `docs/audits/reports/PRODUCTION_READINESS.md`
- `docs/audits/reports/TIMER_UX_AUDIT_PROGRESS.md`
- `docs/audits/reports/TIMER_UX_AUDIT_REPORT.md`
- `docs/audits/reports/UI_AUDIT_PROGRESS.md`
- `docs/audits/reports/UI_IMPLEMENTATION_REPORT.md`
- `docs/audits/reports/UI_UX_AUDIT_REPORT.md`
- `docs/branding/BRANDING_IMPLEMENTATION_REPORT.md`
- `docs/compliance/ACCESSIBILITY_SERVICE_COMPLIANCE.md`
- `docs/compliance/ACCOUNT_DELETION.md`
- `docs/compliance/COMPLIANCE_PROGRESS.md`
- `docs/compliance/CORE_ENGINE_COMPLIANCE_REVIEW.md`
- `docs/compliance/DATA_INVENTORY.md`
- `docs/compliance/DATA_RETENTION_AND_DELETION.md`
- `docs/compliance/DATA_SAFETY.md`
- `docs/compliance/FAMILIES_AND_CHILD_SAFETY.md`
- `docs/compliance/FIRESTORE_SECURITY.md`
- `docs/compliance/GOOGLE_PLAY_COMPLIANCE.md`
- `docs/compliance/LEGAL_REVIEW_CHECKLIST.md`
- `docs/compliance/PERMISSIONS_AND_APIS.md`
- `docs/compliance/PLAY_POLICY_RESEARCH_NOTES.md`
- `docs/compliance/PLAY_STORE_LEGAL_STATUS.md`
- `docs/compliance/PLAY_STORE_SUBMISSION_CHECKLIST.md`
- `docs/compliance/PLAY_SUBMISSION_PACKAGE.md`
- `docs/compliance/PRIVACY_REQUIREMENTS.md`
- `docs/compliance/README.md`
- `docs/compliance/data_safety_guide.md`
- `docs/compliance/keystore_setup_guide.md`
- `docs/compliance/privacy_policy.md`
- `docs/compliance/store_listing_copy.md`
- `docs/product/FuturePlan.txt`
- `docs/product/ScrollGuard_Parental_Control_MVP.md`
- `docs/product/walkthrough.md`
- `docs/release/00_START_HERE.md`
- `docs/release/01_RELEASE_READINESS.md`
- `docs/release/02_PRODUCTION_CHECKLIST.md`
- `docs/release/03_ARCHITECTURE.md`
- `docs/release/04_POLICY_SOURCE_REGISTER.md`
- `docs/release/05_SECURITY_AUDIT.md`
- `docs/release/06_PERMISSION_MATRIX.md`
- `docs/release/07_ACCESSIBILITY_DECLARATION.md`
- `docs/release/09_PRIVACY_POLICY.md`
- `docs/release/10_TERMS_AND_CONDITIONS.md`
- `docs/release/11_DATA_SAFETY_ANSWERS.md`
- `docs/release/16_BATTERY_OPTIMIZATION.md`
- `docs/release/17_TEST_REPORT.md`
- `docs/release/18_RELEASE_SIGNING_GUIDE.md`
- `docs/release/19_AAB_BUILD_GUIDE.md`
- `docs/release/20_PLAY_CONSOLE_STEP_BY_STEP.md`
- `docs/release/21_STORE_LISTING.md`
- `docs/release/22_REVIEWER_INSTRUCTIONS.md`
- `docs/release/23_CLOSED_TESTING_GUIDE.md`
- `docs/release/24_PRODUCTION_ACCESS.md`
- `docs/release/25_RELEASE_AND_ROLLBACK.md`
- `docs/release/27_KNOWN_LIMITATIONS.md`
- `docs/release/28_REJECTION_PREVENTION.md`
- `docs/release/29_OWNER_ACTIONS_REQUIRED.md`
- `docs/release/30_FINAL_GO_NO_GO.md`
- `docs/release/BACKUP_RESTORE_VERIFICATION.md`
- `docs/release/DATA_FLOW_MATRIX.csv`
- `docs/release/FINAL_GO_NO_GO_REPORT.md`
- `docs/release/FINAL_OWNER_ACTIONS_REQUIRED.md`
- `docs/release/FINAL_PLAY_CONSOLE_GUIDE.md`
- `docs/release/FINAL_PRODUCTION_CHECKLIST.md`
- `docs/release/OWNER_ACTIONS_REQUIRED.md`
- `docs/release/OWNER_GUIDE_EN_TE.html`
- `docs/release/PERSONAL_EDITION_MASTER.md`
- `docs/release/PLAY_STORE_SUBMISSION.md`
- `docs/ui/FAMILY_CONNECTION_UI.md`
- `IMPLEMENTATION_PLAN.md`
- `docs/ui/MINUTEMINE_USER_JOURNEY.md`
- `docs/ui/PERMISSION_GUIDANCE_INVENTORY.md`
