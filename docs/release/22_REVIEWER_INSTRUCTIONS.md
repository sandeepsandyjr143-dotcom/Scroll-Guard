> **Superseded for the Personal Edition (2026-12-23).** This file describes the combined Personal + Family build. For the Personal Edition use PERSONAL_EDITION_MASTER.md, PLAY_STORE_SUBMISSION.md and OWNER_ACTIONS_REQUIRED.md. Family, Firebase and pairing content here is historical.

# 22 — Reviewer access instructions

Covers `REVIEWER_ACCESS_INSTRUCTIONS.md`, `REVIEWER_TEST_SCENARIOS.md`, `REVIEW_ACCOUNT_SETUP.md`. Paste the "App access" text below into Play Console > App content > App access. **Never commit the credentials**; enter them only in the Console form.

## Personal build
No sign-in is needed. Text for Console:

> All features are available without an account. After install: Welcome > Get started > Personal > Choose apps. Select any app (for example Chrome), set a 1-minute daily limit, then follow the Accessibility screen (Agree and open settings > MinuteMine Blocker > On). Open the chosen app for one minute to see the block screen. Tasks: Home > Tasks > + . Commitment check: Settings > Commitment verification.

## Combined build (Family)
Reviewers need **one parent account and a way to pair a child device** that does not depend on the developer's phone.

Owner setup (once, before submission):
1. Create a dedicated Gmail-free test identity: Remote Family parent account with email/password (e.g. a mailbox the owner controls). Do not use 2-step/OTP for this login; Play requires reusable credentials.
2. Confirm the account can sign in from any country (no geo-restriction in Firebase Auth).
3. Do not pre-pair a child: pairing needs both devices, which the reviewer controls.

Console text:
> Family mode needs two Android devices (or two emulators). Device 1 (parent): Family > Remote > sign in with the credentials provided. Tap Add child to show a pairing code and QR. Device 2 (child): install the app, Welcome > Family > This is my child's phone > enter the code (or scan the QR). The child shows a permanent "managed by MinuteMine Family" notification. On the parent, pick an app and set a 1-minute limit; on the child, open that app for one minute to see the block screen and the "Ask for more time" button; approve on the parent. Nearby mode (no internet): both devices on the same Wi-Fi, Family > Nearby, follow the on-screen pairing. Account deletion: parent > Family > Delete My Account.

## Scenario checklist
Personal limit · cycle/cooldown · schedule · focus session · task reminder + Swipe to Complete · commitment check (5 questions, screenshot blocked) · Family pairing (remote and nearby) · parent sets 0 min → child blocked · parent sets 5 min → child unblocked within seconds · extra-time request/approve · service stopped warning · unpair · delete account.
