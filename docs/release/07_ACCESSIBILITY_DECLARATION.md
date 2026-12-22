# 07 — AccessibilityService declaration

Covers `ACCESSIBILITY_DECLARATION.md`, `ACCESSIBILITY_DISCLOSURE_COPY.md`, `ACCESSIBILITY_VIDEO_SCRIPT.md`, `ACCESSIBILITY_USE_CASE_EVIDENCE.md`.

## Configuration (evidence: `app/src/main/res/xml/accessibility_service_config.xml`)

| Attribute | Value | Why |
|---|---|---|
| accessibilityEventTypes | `typeWindowStateChanged\|typeWindowsChanged` | Only window changes; no text, click, scroll or focus events |
| canRetrieveWindowContent | true | Required for `getWindows()` / `rootInActiveWindow.packageName` and window bounds (split screen, Recents, floating windows). No node text is read |
| accessibilityFlags | `flagRetrieveInteractiveWindows` | List all interactive windows to cover a restricted app in split screen |
| isAccessibilityTool | not declared | MinuteMine is not a disability tool (policy: monitoring apps are not accessibility tools) |
| Global actions / performAction | none | Code comment at `BlockerAccessibilityService.kt` ~L670: block screen returns home with a plain launcher intent, not `performGlobalAction` |

Code audit (2026-12-22): `BlockerAccessibilityService` uses `rootInActiveWindow.packageName`, `windows[].root.packageName`, window type and `getBoundsInScreen`. Grep for `findAccessibilityNodeInfos`, `getText`, `event.text`, `performAction`, `performGlobalAction`: **no use** on other apps' content. Nothing from the service is logged except package names at debug level and nothing is transmitted except, on a paired child, per-app minutes for parent-restricted apps.

The service is not used to: block Settings or uninstall, start activities from the background to bypass Android limits, read screen content, or act autonomously. Blocking decisions are deterministic rules set by the user or parent.

## Prominent disclosure (in-app, before Android's settings)

Screen: `onboarding/AccessibilityIntroActivity` stage "Why Accessibility?" (also opened from Setup Guide). Buttons: **Agree and open settings** (affirmative) / **Not now** (decline → toast "You can turn it on later in Settings. Your limits stay saved."). Nothing is preselected; Android's own warning follows.

Copy (strings `intro_why_*`):
- MinuteMine uses the Accessibility service to see which app is open and where its windows are, so it can show a block screen when a limit you chose is reached. It reads only the app's name and window position.
- Personal Mode: your rules and time used in chosen apps are stored only on this phone.
- Family Mode: time used in parent-restricted apps, and whether protection is on, is shared with your paired parent.
- MinuteMine does not read screen text, messages, passwords or what you type, and takes no screenshots. You can turn it off any time in Settings > Accessibility > MinuteMine Blocker. If you choose Not now, limits are saved but not enforced. Android will show its own warning next; read it and decide for yourself.

## Play Console declaration text (suggested)

> MinuteMine is a digital-wellbeing app. Its core feature is limiting the apps the user (or, in Family mode, the user's parent) chooses. The AccessibilityService detects which app's window is in the foreground, and the window bounds of visible apps, so the app can display a block screen over a restricted app when its limit, break cycle, schedule or focus session applies, including in split-screen and Recent apps. It does not read text or content, does not perform actions on other apps, and does not transmit window data. The user enables it after an in-app disclosure and can disable it in Settings at any time.

## Demo video script (record on a real device, 1–2 min, upload unlisted to YouTube)

1. Fresh install → Welcome → choose Personal.
2. Choose apps → select Instagram → set a 1-minute daily limit.
3. Disclosure screen: read it, tap **Not now** → show limits saved but not enforced.
4. Reopen → **Agree and open settings** → Android Accessibility → enable MinuteMine Blocker → accept Android's dialog.
5. Open Instagram, wait 1 minute → block screen appears.
6. Disable the service in Settings → MinuteMine shows the "can't block apps" warning.
(Combined build: also show Family pairing and the child's persistent notice.)

Status: **NOT RECORDED** — needs the final build on an authorised device.
