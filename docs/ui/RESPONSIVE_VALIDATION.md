# MinuteMine Personal Edition — Responsive & Accessibility Validation

Branch: `feature/mm-ui-final-20261228` (base `278201c`).

## Layout Engineering Checks (Static Review)
- All primary screens wrap content in `NestedScrollView` / `ScrollView` with `fillViewport="true"` and `applyEdgeToEdge(binding.root)`.
- Interactive buttons, weekday selectors, switches, and checklist rows enforce `>= 48dp` touch targets.
- `PinActivity` dynamically sets `progressSteps.max = s.total` and `tvStepProgress = Question X of Y` (handles both 5-question and 10-question formats without clipping or mismatch).
- `SleepModeActivity` weekday pills use weighted `0dp` columns so `M T W T F S S` evenly adapts from `320dp` to tablet widths.
- Original Sleep artwork (`res/drawable-nodpi/sleep_art_*.webp`) uses `scaleType="centerCrop"` inside responsive `match_parent` containers (total footprint **50.5 KB**).
- `FLAG_SECURE` remains set before `super.onCreate()` in `PinActivity`. TalkBack is unaffected by `FLAG_SECURE`.
- Animations respect system `ANIMATOR_DURATION_SCALE` (reduced motion).

## Runtime Screenshot Evidence Matrix
`adb devices -l` returned empty on 2026-12-28 (no physical device or emulator attached). All runtime matrix cells are honestly marked **NOT TESTED**:

| Width / Config | Light | Dark | Font 100% | Font 130–200% | Landscape / Split |
|---|---|---|---|---|---|
| 320dp compact phone | NOT TESTED | NOT TESTED | NOT TESTED | NOT TESTED | NOT TESTED |
| 360dp standard phone | NOT TESTED | NOT TESTED | NOT TESTED | NOT TESTED | NOT TESTED |
| 393dp / 412dp phone | NOT TESTED | NOT TESTED | NOT TESTED | NOT TESTED | NOT TESTED |
| 480dp / 600dp+ tablet | NOT TESTED | NOT TESTED | NOT TESTED | NOT TESTED | NOT TESTED |
| Compact PiP / floating window | NOT TESTED | NOT TESTED | NOT TESTED | NOT TESTED | NOT TESTED |

> Physical-device visual QA on the owner's POCO F6 (HyperOS) must be completed before Play submission.
