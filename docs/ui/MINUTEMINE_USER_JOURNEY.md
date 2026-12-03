# MinuteMine User Journey

1. **Native Splash (`values-v31/themes.xml`)** — Displays the official Time-Prism "M" icon (`ic_minutemine_splash`) against the DayNight background with zero artificial delay.
2. **First Launch (`WelcomeActivity.kt`)** — 3 concise steps without immediate permission prompts:
   - *Welcome:* `Every minute belongs to you.` + `Get started` / `Explore the app` / `Privacy policy`.
   - *Privacy & Overview:* `Your time. Your data. Your control.` (personal usage stays local, no account required, user controls every permission).
   - *Experience Choice:* `Personal Focus` → `SetupGuideActivity`, or `Family Control` → `ParentalControlActivity`.
3. **Home Dashboard (`MainActivity.kt`, `activity_main.xml`)** — Top bar with `MinuteMine` mark & `SettingsActivity`, genuine `cardHealthPill` status, centered Focus timer + `progressFocusCycle` ring, compact `End session` action, live `rvHomeManagedPreview` (genuine icons + status), and 4-tab `BottomNavigationView` (`Home`, `Apps`, `Insights`, `Family`).
4. **Apps & Rule Editor (`MainActivity.kt`, `RuleAppPickerSheet.kt`, `AppTimerSettingsDialog.kt`)** — Searchable installed-app picker with genuine icons, 1–180 minute Repeating Cycle / Daily Allowance / Schedule rules.
5. **Blockers (`BlockActivity.kt`, `BlockerAccessibilityService.kt`)** — Genuine blocked app icon, `[App] paused`, authoritative countdown, non-repeating `MotivationalLibrary`, `Go home`, and compact themed split-screen / floating-window pane overlays.
6. **Insights (`UsageStatsActivity.kt`)** — Weekly chart, time saved, completed cycles, top blocked apps with genuine icons, and `"Your progress starts here"` empty state.
7. **Settings (`SettingsActivity.kt`)** — Appearance (`System default`, `Light`, `Dark`), Motivation toggle & category, Protection health, Privacy & Clear local data, About MinuteMine.
