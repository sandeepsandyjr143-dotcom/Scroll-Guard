# Owner actions required (Personal Edition)

Only the owner can do these. Claude has done none of them.

## Before any release
1. **Connect the POCO F6 and approve USB debugging**, then let Claude install the debug build with `adb install -r`. This keeps your data. Device checks are still pending:
   - Family notification gone (`dumpsys notification`, `alarm`, `jobscheduler`);
   - block latency median / P95 / max;
   - Recents and split-screen;
   - 100 rapid reopenings for One More Minute;
   - a Sleep night across midnight;
   - bedtime reminder;
   - task-reminder vibration;
   - HyperOS "Clear all" recovery.
2. **Merge decision:** `feature/minutemine-personal-sleep` already contains Antigravity's `feature/mm-ui-sleep`. Decide when it goes to `main`.
3. **`canRetrieveWindowContent`:** accept the justification in PLAY_STORE_SUBMISSION §3, or ask for a HyperOS test with it set to `false`.
4. **`USE_FULL_SCREEN_INTENT`:** keep it and declare it, or remove it before submission (recommended if Play rejects it).
5. **Signing:** keep the upload keystore and `keystore.properties` outside the repository. Claude will not generate replacement production keys.
6. **Legal:** publish a real privacy policy and terms with your real contact details at a URL you control. No placeholder legal text; Claude has not verified any website URL as live.

## In Play Console
7. Create or confirm the app (`com.scrollguard`), accept the agreements, and fill in:
   - Data safety (draft in PLAY_STORE_SUBMISSION §4);
   - Accessibility declaration (§3);
   - foreground-service, exact-alarm and full-screen-intent declarations (§2);
   - content rating;
   - target audience.
8. Upload the signed AAB to a **closed test** and recruit real testers. Do not fabricate testers or testing days.
9. Approve the store listing text (§5) and screenshots taken from the real build.
10. Submit for review and decide on the production rollout.

## Not needed any more (Family removed)
- Firebase project, Firestore rules deployment, billing, Google Sign-In configuration, parent accounts, account deletion page.
- Nothing was deleted from your Firebase project. Deleting it is your choice and is separate from this release.
