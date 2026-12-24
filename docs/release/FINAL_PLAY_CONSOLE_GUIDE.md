# Play Console guide: MinuteMine Personal (2026-12-24)

Requirements were checked against official pages on 2026-12-24. The pages showed no last-updated date. Re-check them before you submit.

- **Target API.** "New apps and app updates must target Android 16 (API level 36) or higher" (from Aug 31 2026). MinuteMine targets 36, so it complies.
- **Accessibility API** (Play Help 10964491). MinuteMine is **not** an accessibility tool, so do not declare `isAccessibilityTool`. You need all of the following:
  - An in-app prominent disclosure shown during normal use, separate from other data disclosures, with affirmative consent. This already exists (`AccessibilityIntroActivity`).
  - A Play Console declaration explaining why the API is used and stating that no personal data is collected through it.
  - A video of the disclosure and consent screen.
  - Using the API for deterministic rules ("if app X is in front during its cooldown, cover it") is allowed. Autonomous agent-style action is prohibited, and MinuteMine performs no actions.
- **Full-screen intent** (source.android.com FSI limits). Play revokes it at install for apps without calling or alarm features. See owner decision 6.
- **Foreground service, special use.** Declare the focus-session timer use case and attach a short video.
- **Exact alarms.** Use `SCHEDULE_EXACT_ALARM` (user-granted), not `USE_EXACT_ALARM`.
- **Data safety.** No data is collected or shared, and there is no network permission. Fill in the form only after inspecting the signed AAB and Play's pre-launch report. Do not claim "no data collected" before then.
- **Usage access.** `PACKAGE_USAGE_STATS` is user-granted special access. Explain it in the listing and in the app.

## Submission order

1. Owner device checks.
2. Signed AAB.
3. Internal testing.
4. Closed testing.
5. Production.

Approval is never guaranteed.
