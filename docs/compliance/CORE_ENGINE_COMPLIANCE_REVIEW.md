# Core engine — security, privacy & Play policy review (feature/sg-core)

Scope: changes on `feature/sg-core` (contract v1.1). Reviewed 2026-11-30 against the official
Play Console help pages listed at the end. Policy text changes often; re-check before submission.

## 1. Accessibility API (highest Play risk)

| Requirement | Status |
|---|---|
| Not declared as an accessibility tool (`isAccessibilityTool` absent in `accessibility_service_config.xml`) | Correct. Play lists *monitoring apps* among apps that are **not** accessibility tools. Do not add the flag unless Google's current text explicitly allows it for parental-control apps (an unofficial mirror claims a temporary allowance; unverified). |
| Prominent in-app disclosure + affirmative consent before sending the user to Accessibility settings, separate from other disclosures | Exists (`SetupGuideActivity.showAccessibilityDisclosure`, UI-owned). **Action (UI):** wording must now also cover per-app usage timers and cooldowns, not only focus sessions and parent daily limits. Same for `@string/accessibility_description`. |
| Play Console Accessibility declaration (non-tool) with video | **Action (owner):** must be submitted; not something code can satisfy. |
| No autonomous action-taking via the API | Compliant: the service only reads the active window package and launches ScrollGuard's own block screen / overlay. It never performs gestures or actions in other apps. |
| Data read via the API | Only `packageName` of the active/visible windows and window bounds. No text, no content, no keystrokes. `canRetrieveWindowContent` is needed only for `rootInActiveWindow.packageName`. |

## 2. Data minimization (what leaves the device)

| Data | Destination | Notes |
|---|---|---|
| Installed launchable apps: package name + label only | Firestore `catalog/current` (paired child only) | Now pushed on change only (hash), not on a timer. Icons, versions, install dates are never sent. |
| Per-app consumed seconds (parent-restricted apps only), accessibility health, last-seen | Firestore `status/current` | Unchanged scope. Per-app cycle/cooldown counters **stay local** (Room); they are not uploaded. |
| Usage events (UsageStatsManager) | Never uploaded | Read locally, only if the user grants Usage Access, only to recover foreground time in a window where the service was not running. |
| Personal per-app rules | Never uploaded | Local Room only. |

No new permissions were added. `PACKAGE_USAGE_STATS` was already declared (optional, user-granted).
No `QUERY_ALL_PACKAGES`: discovery uses LauncherApps + the existing LAUNCHER `<queries>` entry.

## 3. Authorization (Firestore rules) — fixed and emulator-tested (55/55)

1. Parent Family Hub `families where parentUid == uid` was **always denied** (functional break).
   Now `allow list` only for queries constrained to the caller's own uid.
2. Binding `parentUid` no longer possible without consuming the family's current pairing code in
   the same atomic write (`getAfter`). Previously any signed-in user who knew a familyId could
   become its parent.
3. A child can no longer pair itself as its own parent.
4. Per-app policy docs: allow-listed fields, typed and range-checked.
5. TIME requests: `minutes` bounded 1..240.

Rules were only ever tightened. No rule was weakened to make sync pass.

## 4. User consent & legitimate controls preserved

* Exempt from all blocking: ScrollGuard, default launcher, System UI, **Settings**, package
  installer / permission controller, default dialer, emergency apps. The user can always reach
  Settings to disable the accessibility service or remove Device Admin. This now also applies to
  the personal Focus Timer: blocking Settings could prevent reaching legitimate Android controls.
* Removing Device Admin is always honoured (uninstall works). It no longer ends a Focus session.
* No covert persistence: no hidden services, no self-re-enabling, no evasion of the OS. Health
  monitoring *reports* when enforcement stops; it never tries to prevent the user from stopping it.

## 5. Honest limits (must not be marketed away)

* Android does not guarantee that any app can block every app on every manufacturer. OEM battery
  managers can kill the accessibility service. ScrollGuard detects and reports this; it cannot
  prevent it.
* Home/Recents cannot be blocked without Device Owner (kiosk) provisioning.
* Clock tampering: within one boot, wall-clock changes have no effect (TrustedClock). A reboot
  combined with a manual clock change (auto time off) can still shift a cooldown deadline, but
  never beyond the configured cooldown length.
* PiP / split-screen: the focused window is what gets counted; a blocked app in PiP is covered by
  the overlay but its PiP time is not counted as usage.
* Same-day parent bonus uses the parent device's calendar day. Families in different time zones
  can see the bonus apply to an adjacent day.

## Sources
- [Play Console Help — Use of the AccessibilityService API](https://support.google.com/googleplay/android-developer/answer/10964491?hl=en)
- [Play Console Help — Families policies](https://support.google.com/googleplay/android-developer/answer/9893335?hl=en)
- [Play Console Help — Upcoming new policies](https://support.google.com/googleplay/android-developer/answer/14554743)
- [Android Developers — Play Monthly, January 2026](https://developer.android.com/newsletter/play-monthly/2026/content/january)
