# MinuteMine Personal Edition — UI Implementation

- **Branch:** `feature/mm-ui-sleep` (branched from integration checkpoint `5cef25c`)
- **Worktree:** `C:\Users\prabh\Downloads\MinuteMine-ui`
- **Owner:** Antigravity (UI/UX & Frontend Lead)
- **Status:** Functional Android UI implemented; backend enforcement/wallet/penalty hooks documented in `docs/agent-coordination/SLEEP_UI_CONTRACT.md`.

## Navigation (5 Tabs)
`menu/menu_bottom_nav.xml` implements the five primary destinations:
1. **Home** (`nav_home`) — `MainActivity` (includes compact Sleep Mode summary card).
2. **Apps** (`nav_apps`) — `MainActivity` Apps tab (per-app rules & expandable **One More Minute** UI in `AppTimerSettingsDialog`).
3. **Sleep** (`nav_sleep`, center crescent moon icon) — `ui/sleep/SleepModeActivity`.
4. **Tasks** (`nav_tasks`) — `tasks/TasksActivity` (polished reminder spacing in `activity_task_reminder.xml`).
5. **Insights** (`nav_insights`) — `UsageStatsActivity`.

Settings stays top-right on Home (`btnSettings`) and now exposes:
- **Personal promise** (`ui/promise/PersonalPromiseActivity`) — local-only, max 240 chars, Edit/Delete/Skip, displayed inside `BlockActivity` during interruptions.
- **Notifications** (`ui/notifications/QuietNotificationSettingsActivity`) — quiet-by-default master toggle; optional messages default to OFF.
- **How Sleep Mode works** (`ui/sleep/SleepOnboardingActivity`) — 3-slide optional walkthrough.
- **Privacy Centre** (`ui/privacy/PrivacyCentreActivity`) — plain-language local data overview, live permission states (Accessibility, Usage Access, Notifications), clear promise, clear local history.

## Family Source Preservation
Per coordination rules, no Family / Parental Control source files were deleted or modified. Claude Code is handling the verified backup and removal on `feature/minutemine-personal-sleep` in `MinuteMine-p0`.
