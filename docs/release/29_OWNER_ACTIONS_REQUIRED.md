> **Superseded for the Personal Edition (2026-12-23).** This file describes the combined Personal + Family build. For the Personal Edition use PERSONAL_EDITION_MASTER.md, PLAY_STORE_SUBMISSION.md and OWNER_ACTIONS_REQUIRED.md. Family, Firebase and pairing content here is historical.

# 29 — Owner actions required

Also `OWNER_ACTIONS_REQUIRED.md`. Everything here needs the owner's identity, accounts, money, legal authority or physical devices. Engineering cannot do these.

## Decisions (please answer first)

| # | Decision | Recommendation | Why |
|---|---|---|---|
| D1 | Which build goes to Play first: **personal** or **combined**? | **personal** (`bundlePersonalRelease`) | Monitoring policy requires apps "exclusively designed and marketed" for parents; combined app is mixed-purpose (03) |
| D2 | Keep Device Admin "uninstall protection" in Play builds? | **No** (already removed in personal) | Malware policy: "Don't use device admin features to block uninstallation" (08) |
| D3 | Keep `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`? | Remove unless you can justify it as core | Play restricts it; support page gives manual steps instead |
| D4 | Family later as a separate app (new package name)? | Yes, when its device tests pass | 03 option B |
| D5 | Enable Firebase billing (Blaze)? | Only before ~100 active Remote families | 26 |

## Identity and accounts
1. Developer account type (personal/organization), identity and contact verification, Android developer verification of `com.scrollguard`.
2. Legal developer name/entity and (if required) address to publish in the privacy policy and listing.
3. **Support email**: the site and old policy use `scrollguardd@gmail.com` (ScrollGuard era). Confirm it is yours and monitored, or give a MinuteMine address; then update `website/` (search-replace).
4. Accept Play agreements yourself.

## Website
5. Host `website/` on an HTTPS domain you control (GitHub Pages, Firebase Hosting free tier, Netlify, Cloudflare Pages). Replace `https://minutemine.example` in `website/sitemap.xml` with the real domain. Set the privacy effective date in `website/privacy/index.html`.
6. Check each URL loads logged-out, on mobile data, from outside your network. Enter privacy and deletion URLs in Play Console.
7. Have the privacy policy and terms reviewed by a qualified lawyer (13 L1–L5).

## Signing and upload
8. Create the upload keystore and store it safely (18). Build the signed AAB. Enrol in Play App Signing.
9. Upload to Internal testing; install from Play on your POCO and check everything.

## Devices and evidence
10. Record the Accessibility demo video (07) and FGS video (16) on a real phone; upload unlisted to YouTube.
11. Capture up to 8 real screenshots from the final build with demo data (21).
12. Run the device regression matrix (17) on your POCO and a second phone, including the P0 family scenarios.
13. Recruit ≥12 real testers for 14 continuous days if your account requires it (23).

## Firebase (combined build only)
14. Review then deploy `firestore.rules` yourself (`firebase deploy --only firestore:rules`); add the Play app-signing SHA-1/SHA-256 to Firebase.
15. Create the reviewer parent account with reusable credentials (22); enter them only in Play Console.

## Repository
16. Review and merge `release/mm-rc1` into `main` yourself (no force-push was used).
