# Owner actions required (2026-12-24)

These need you, your phone, your accounts or your decision. Claude has not done any of them.

## Phone (blocking for release)

1. **Connect the POCO F6 over USB and approve USB debugging.** Then install with data kept: `adb install -r app-debug.apk`. Never uninstall first.
2. **Re-test the recorded defects** (scripts are in `docs/audits/FINAL_REGRESSION_TEST_RESULTS.md`):
   - the Instagram cooldown, including the Dual App clone;
   - reopening from Recents;
   - floating YouTube;
   - WhatsApp during Sleep;
   - App finder during Sleep;
   - turning Sleep off (10 questions);
   - task reminders;
   - One More Minute (100 reopens).
3. On the phone, lock MinuteMine in Recents and allow Autostart, "Display pop-up windows while running in the background", Floating notifications and Lock-screen notifications. Then test once with them off and once with them on.
4. Run "Clear all" in Recents, then report what `adb shell dumpsys accessibility` shows (§16).
5. Tell us whether the Instagram you used was the Dual App copy.

## Decisions

6. **USE_FULL_SCREEN_INTENT.** Google Play revokes it at install for apps that are not calling or alarm apps (Android 14+). Choose one:
   - keep it and fill in the Play declaration, knowing it will likely be rejected or revoked;
   - remove it (Claude recommends this), so attention reminders use a heads-up notification on every install.
7. **Message library (§18).** Expanding to 440/450/220/250/500 original messages was **not done** in this pass. The library currently has 140 personal and moment messages plus the commitment library. Decide whether release waits for it.
8. **Branch naming.** `release/minutemine-personal` points at the old combined build (`5cef25c`) and contains Family code. Approve creating `release/minutemine-personal-1.0` from the merged hardening branch, and decide whether to rename the old one.
9. **Merge the hardening PR into `main`** once the device checks above pass.

## Accounts and legal (Claude must not do these)

10. Play Console: developer identity, payment, accepting agreements, app content forms:
    - Data safety;
    - Accessibility API declaration with its video;
    - Foreground service special use;
    - Full-screen intent, if kept;
    - Target audience.
11. **Signing.** Keep your upload keystore outside the repository. Set the four `SCROLLGUARD_RELEASE_*` variables locally or as CI secrets. Claude did not create or touch any keys. The artifacts built here are **unsigned**.
12. **Privacy policy website.** Update it to the offline Personal app (no Firebase, no Family) and publish it. Claude has not verified any URL as live.
13. Closed testing with real testers (Play's required testing period, if it applies to your account). Claude will not report any tester activity that did not happen.
