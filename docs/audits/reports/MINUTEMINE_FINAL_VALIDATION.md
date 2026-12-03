# MinuteMine Final Validation Report

- **Branch:** `integration/mm-release` (Worktree: `C:\Users\prabh\Downloads\ScrollGuard-main\MinuteMine-integration`)
- **Repository:** `https://github.com/sandeepsandyjr143-dotcom/Scroll-Guard`

---

## 1. Key Fixes & Improvements Landed
1. **P0 Split-Screen & Window-Transition Fix (`BlockerAccessibilityService.kt`):**
   - Added `eventPkg` fallback from `TYPE_WINDOW_STATE_CHANGED` and `(w.isActive || w.isFocused)` fallback in `snapshotWindows()` when a newly attaching split-screen `TYPE_APPLICATION` window transiently reports `w.root == null`.
   - Added a bounded **75 ms `recheckRunnable`** (max 6 retries, cancelled in `onDestroy()` and whenever no transient-null app window exists) so split-screen transitions do not wait for the 1,000 ms tick.
   - Upgraded split-screen/floating pane cover overlays to use MinuteMine DayNight colors (`sg_background`, `sg_text_primary`, `mm_orange`) and display the genuine blocked app icon (`InstalledAppRepository.loadIcon`).
2. **Launcher Icon & Home Dashboard Visual Fixes:**
   - Removed legacy `drawable-*/app_icon_fg.png` and `app_icon_mono.png` overrides that shadowed the new Time-Prism "M" vector (`app_icon_fg.xml`, `app_icon_mono.xml`).
   - Fixed `activity_main.xml` root `CoordinatorLayout` background, resized focus progress ring (`204dp` / `32sp`), added `cardHealthPill`, `rvHomeManagedPreview` (live managed apps with genuine icons), and `bottom_nav_item_color.xml` selector.
   - Added genuine app icons to `UsageStatsActivity.kt` top-blocked rows.
3. **First-Launch Onboarding & Overlay Cleanup:**
   - Added `WelcomeActivity.kt` + `activity_welcome.xml` (`Every minute belongs to you` → `Your time. Your data. Your control` → `Personal Focus` / `Family Control`).
   - Hid the obsolete Overlay permission card in `activity_setup_guide.xml`.

---

## 2. Verification Results

| Check | Status | Observed Result |
| :--- | :--- | :--- |
| `./gradlew.bat --no-daemon testDebugUnitTest` | **PASS** | **124 tests**, 0 failures, 0 errors, 0 skipped |
| `./gradlew.bat --no-daemon lintDebug` | **PASS** | **0 errors**, 133 warnings |
| `./gradlew.bat --no-daemon lintRelease` (pre-last UI/onboarding edit) | **PASS** | 0 errors (`task-1194`) |
| `./gradlew.bat --no-daemon assembleDebug` | **PASS** | `app/build/outputs/apk/debug/app-debug.apk` |
| `./gradlew.bat --no-daemon assembleRelease` & `bundleRelease` (pre-last UI/onboarding edit) | **PASS** | Unsigned release APK/AAB built (`task-1194`) |
| Physical Device (`a2735d20`) — Earlier Session | **PASS (partial)** | Installed & launched `MainActivity`; captured `mm_home.png` & `mm_dash.png`, which exposed legacy PNG icon override & timer ring sizing |
| Physical Device — Post-Fix Install, Split-Screen Latency & 100-Transition Stress Test | **NOT TESTED** | `adb devices -l` returned empty at final verification |
| Offline Family Transport (`OFFLINE_FAMILY_CONTRACTS.md`) | **BLOCKED** | Contract not yet published by Core; existing Firebase Family flows preserved |
