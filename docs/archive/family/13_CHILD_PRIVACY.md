# 13 — Children, families and law

Covers `TARGET_AUDIENCE_ASSESSMENT.md`, `FAMILIES_POLICY_REVIEW.md`, `CHILD_PRIVACY_REVIEW.md`, `LEGAL_REVIEW_REQUIRED.md`.

## Target audience recommendation
- **Personal build:** 18+ (or 16+ after legal review). The app is for self-directed screen-time control; motivational content and the commitment check are written for adults. Choosing 18+ is accurate, not an evasion: the build is not designed for children.
- **Combined/Family build:** the *installing users* are parents (18+). The child device runs the app under parental setup. Play's target audience asks who the app is designed for; if children are included, the Families policy applies (no AAID/device IDs from children — already met; SDKs must be Families-certified — Firebase Auth/Firestore is not an ads SDK; verify against the current Families self-certified SDK list).

## Engineering facts
No ads SDK, no AAID, no device hardware IDs, no location, no contacts. Child data limited to restricted-app minutes, launchable app list and protection state. Child device shows a persistent managed notice. Parent authorisation through in-person pairing.

## Legal review required (not engineering conclusions)
- L1 India DPDP Act 2023 and DPDP Rules: verifiable parental consent for processing a child's data, effective dates of the Rules' phases — **not verified from official sources this session.**
- L2 Developer identity, address and grievance contact required by Indian law and Play.
- L3 Whether parent-visible child usage is "sharing" for Data safety.
- L4 Terms/privacy drafts (website/) approval; governing law; age of digital consent per country.
- L5 International distribution (COPPA US, GDPR-K EU/UK AADC) if not India-only.
