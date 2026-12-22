# 20 — Play Console step by step (owner guide)

Interface names follow Play Console as documented in Help Center pages reviewed 2026-12-22; Google changes labels often — follow the closest match. ★ = owner-only action.

| # | Where | What / recommended answer | Evidence / file |
|---|---|---|---|
| 1 | play.google.com/console | ★ Sign in with the developer Google account | — |
| 2 | Account type | ★ Personal or Organization (organization needs a D-U-N-S number; avoids the 12-tester rule) | 23 |
| 3 | Identity verification | ★ Complete identity + contact verification (legal name, address, phone, email) | 29 |
| 4 | Android developer verification | ★ Follow any Console banner for developer verification of package names | 29 |
| 5 | Home > Create app | Name **MinuteMine**, default language English (India or US), App, Free | 21 |
| 6 | Declarations on create | Accept Developer Program Policies and US export laws ★ (legal acceptance is the owner's) | — |
| 7 | Grow > Store presence > Main store listing | Title, short + full description, icon 512, feature graphic, ≥2 phone screenshots | 21, `release-assets/` |
| 8 | Store settings | Category Productivity; contact email ★; website URL (optional) | 21 |
| 9 | Policy > App content > Privacy policy | Hosted URL of `website/privacy/` ★ | 09 |
| 10 | App content > App access | Personal: "All functionality available without special access". Combined: instructions + credentials | 22 |
| 11 | App content > Ads | **No, my app does not contain ads** | `app/build.gradle` (no ad SDK) |
| 12 | App content > Content rating | IARC questionnaire: utility/productivity; no violence, sexual content, gambling, user-generated content sharing; Combined: "shares user location" No; "allows users to interact" No | — |
| 13 | App content > Target audience | Personal: 18+. Combined: see 13 | 13 |
| 14 | App content > Data safety | Personal: no data collected. Combined: table in 11 | 11 |
| 15 | App content > Government apps / Financial / Health | No / No / No (not a health app) | — |
| 16 | App content > Sensitive permissions > Accessibility | Declaration text + video URL; "not an accessibility tool" | 07 |
| 17 | Foreground service | specialUse text + video | 16 |
| 18 | Full-screen intent | "Not alarm or calling app" — permission requested from user | 04 row 16 |
| 19 | Exact alarm | SCHEDULE_EXACT_ALARM for user task reminders (if asked) | 06 |
| 20 | Monitoring declaration (combined only) | `isMonitoringTool=child_monitoring`; describe parental use | 08 |
| 21 | Data deletion (combined) | Delete-account URL; "users can request deletion" | 12 |
| 22 | Release > Setup > App signing | Use Play App Signing | 18 |
| 23 | Testing > Internal testing | Create release, upload AAB, add your own email, roll out | 19 |
| 24 | Testing > Closed testing | Create track, tester list, opt-in link, 14 days | 23 |
| 25 | Dashboard > Apply for production | Questionnaire from real tester data ★ | 23 |
| 26 | Pre-launch report | Review crashes/accessibility warnings after each upload | — |
| 27 | Quality > Android vitals | Watch crash/ANR after release | 25 |
| 28 | Policy > Policy status | Resolve any issues before rollout | 28 |
| 29 | Publishing overview | Turn on Managed publishing | 25 |
| 30 | Production > Create release | Release notes from 21; staged rollout 10 % | 25 |
| 31 | Countries/regions | Start with India; add others only after legal review (13 L5) | 13 |
