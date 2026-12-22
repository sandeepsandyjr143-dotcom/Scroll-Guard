# 23 — Closed testing and production access

Applies if the developer account is a **personal account created after 13 Nov 2023** (answer/14151465): at least **12 testers opted in continuously for 14 days** before applying for production. Testers who leave early do not count. Account type is not known to us — owner to confirm in Play Console (29).

## Plan
- Day 0: upload AAB to Closed testing track, create a Google Group or email list, share the opt-in link.
- Recruit 15–20 real people (buffer for drop-outs) across phone brands: Xiaomi/POCO/Redmi (HyperOS), Samsung, Pixel/Motorola, OnePlus/Realme, and at least one Android 13 and one Android 16 device.
- Days 1–14: testers use the app daily; collect feedback weekly; ship at least one fix update (shows engagement).
- Day 15+: apply for production; answer the questionnaire from real feedback only.

## Recruitment message
> Hi! I'm testing MinuteMine, a free Android app that limits the apps you choose (daily limits, break cycles, focus sessions, tasks). It works offline and has no ads. Could you join the test for 14 days? Tap this link to opt in, install from Play, and use it a little each day. Please stay opted in for the full 14 days. Reply with bugs or ideas anytime. Thank you!

## Tester onboarding
1. Open the opt-in link and tap Become a tester. 2. Install from the Play link. 3. Complete Welcome and choose 1–3 apps. 4. Enable Accessibility when asked. 5. Use normally; report issues with phone model and Android version.

## Daily/weekly checklist for testers
Limit reached → block screen? · Break cycle reopened on time? · Reminder arrived on time? · Any crash? · Did blocking stop after clearing Recent apps? · Battery use acceptable (Settings > Battery > MinuteMine)?

## Feedback form fields
Phone model · Android version · What you did · What you expected · What happened · Screenshot (not of the verification screen) · Severity (blocker/annoying/minor).

## Trackers (create as a shared sheet)
- Bug tracker: id, date, reporter, device, steps, status, fixed-in version.
- Device coverage: tester, brand, model, Android, HyperOS/One UI version.
- Retention: tester, opt-in date, still opted in on day 7 / 14.

## Production access questionnaire (draft answers — fill with real data)
- How did you recruit testers? *Friends, family and colleagues via direct invitation.*
- How easy was it to recruit? *[real answer]*
- Describe engagement and feedback received. *[summarise real feedback]*
- What changes did you make based on feedback? *[list real fixes and versions]*
- Who is the intended audience? *Adults who want to manage their own screen time* (Personal build).
- Is the app ready? *[answer only after the 14 days and fixes]*

Do not fabricate testers, feedback, installs or ratings.
