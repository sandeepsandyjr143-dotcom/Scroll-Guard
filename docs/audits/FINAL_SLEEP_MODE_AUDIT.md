# Final Sleep Mode audit (2026-12-24)

## Authoritative state

- **Settings.** `minutemine_sleep_ui_prefs` holds them, and they are written **only** through `SleepSettingsGate`. Weakening settings are written only by `SleepSettingsGate.applyVerified` after a completed and confirmed challenge.
- **Tonight.** `SleepModeController` keeps the captured `SleepNight` in `mm_sleep_core`. With verification on, edits can only tighten it. A verified change applies tonight through `applyVerifiedChange`.
- **Blocking.** `SleepModeController.candidateFor` feeds into `PolicyResolver` and then into `WindowPlanner`, which is the same decision as every other restriction.
- **Home and Sleep UI** must read the live controller (Antigravity task 11).

## Ten-question disable or weakening flow (§7–§8)

1. The user turns the switch OFF or saves weaker settings.
2. `SleepSettingsGate.save` (or the switch-off check) finds a weakening. **Nothing is saved, and the switch is put back to ON.**
3. A confirmation dialog appears. Choosing *Keep Sleep Mode* or cancelling reloads the saved state.
4. *Continue* launches `PinActivity` with `ApplySleepSettings(exact payload, base fingerprint)`. It asks 10 questions (4 maths covering all three operations, 4 logic, 2 general knowledge), with four options each, one at a time, shown as "Question N of 10". There is a 60 s visible deadline per question and the existing bounded retry delay (0, 0, then +10 s up to 60 s).
5. After question 10, a reflection message and a final *Confirm change* screen are shown. Only Confirm authorizes.
6. `CommitmentChallenge.claim` hands out the operation exactly once. `applyVerified` checks that the saved settings still match the base fingerprint (otherwise "stale", and nothing is applied), writes the settings in one `commit()`, then calls `SleepModeController.refresh()` and `applyVerifiedChange()`.
7. Cancelling, Back, abandoning, or process death before Confirm applies nothing. The challenge state persists and resumes, and unconfirmed state is never executed (`executePendingIfAny` requires AUTHORIZED).

**Weakening** means any of the following (pure function, `SleepSettingsGateTest`):
- turning Sleep off;
- any protected minute of the week lost (earlier wake-up, later bedtime, a removed day, a moved window);
- more free time;
- a newly allowed app;
- less morning protection.

Turning verification off while a Sleep schedule is on also uses the 10-question spec (`CommitmentRepository.specFor`). Tightening changes and reminder changes are always free.

**Accessible alternative.** Verification mode ACCESSIBLE replaces answering with acknowledging each of the 10 messages after a reading pause.

**Safety exit.** Sleep never blocks phone, emergency, SMS default, clock, Settings, the permission controller, the launcher or System UI. Commitment verification is behavioural friction and **not a security boundary**: the user can always uninstall or force-stop the app from Android Settings.

## Scope of what Sleep blocks (D6)

- Only apps with a launcher entry, and never essential or exempt packages.
- No blanket Xiaomi exemption: only the HOME packages, the security centre (`com.miui.securitycenter`, `com.lbe.security.miui`) and the generic essentials are exempt.

## Not verified on a device

All of the above is JVM-tested only. Sleep entry and exit, the free-time wallet on the device, the bedtime reminder and the morning report are listed as NOT TESTED in `FINAL_REGRESSION_TEST_RESULTS.md`.
