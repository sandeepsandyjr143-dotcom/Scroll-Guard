# Final device bug analysis — owner recordings, 2026-12-24

Device (per the owner's brief): POCO F6, model 24069PC21I, Android 16, HyperOS.
Branch: `hardening/final-production-20261224`. Base: `b30e70e` plus Antigravity UI `fcf8644`.

## Evidence that was available

| File named in brief | Present? |
|---|---|
| 337870.mp4, 337871.mp4, 337900.mp4, 337952.jpg, 337953.jpg | **Not found** in Downloads. Not analysed. |
| `WhatsApp Video 2026-12-24 at 10.57.04 AM.mp4` (26.3 s, 480×800) | Analysed frame by frame at 1 fps |
| `WhatsApp Video 2026-12-24 at 10.59.06 AM.mp4` (9.6 s, 480×800) | Analysed frame by frame at 2 fps |

Frames were extracted locally with a portable ffmpeg. The recordings show private chats and feeds, so they are not committed and were not uploaded anywhere. No device was connected over ADB at any point in this session. As a result, nothing below comes from logcat or dumpsys, and every root cause is an inference from the recordings plus the code.

## What the recordings show

**Recording A (10.57.04), cooldown bypass**
- 0:00–0:05. Instagram opens from the home screen. The feed and Reels are fully usable, with no cover and no block screen.
- 0:06–0:07. Recents is shown and the cards clear.
- 0:08–0:09. The app drawer lists **two Instagram icons**, which means a Dual App clone is installed.
- 0:11. MinuteMine shows its splash screen, so this is a cold process start.
- 0:12–0:15. MinuteMine Home says "Protection active: apps restricted now" and shows Instagram as **Blocked, cooldown 28m remaining**.
- 0:16–0:18. Instagram reopened from Recents shows Reels for about a second. Then BlockActivity "Time for a break 28:06" appears.
- 0:19–0:25. Recents, then Instagram again. **Reels and the feed are usable with no cover at all.**

**Recording B (10.59.06), Sleep flicker**
- 0:00.5–0:07.5. WhatsApp opens. The surface reads "WhatsApp is paused · Sleep Mode · Unlocks in 07:28:55 · Go home". That is the accessibility **cover overlay** (`core_pane_blocked_title`), not BlockActivity's Sleep layout. The cover keeps disappearing to blank or black frames and coming back.
- 0:05.5. **The WhatsApp chat list is fully exposed** for a frame.
- 0:08. "**App finder is paused**". Sleep covered a launcher component.

## Defect register

| # | Reported defect | Seen in recordings | Root cause (inferred, no device logs) | Fix in this branch | Device status |
|---|---|---|---|---|---|
| D1 | Instagram usable during an active cooldown | A 0:00–0:05, 0:19–0:25 | Window identity came only from `AccessibilityWindowInfo.root`, falling back to the event package for the active window. On 1 s tick passes (no event), HyperOS returned a null root, so the package was null, the window got no cover, and the fallback path called `applyCovers(emptyList())`. A Dual App clone (other user, content retrieval refused) gives a null root permanently. Home was correct because it reads the engine and not the window list. | `engine/WindowIdentity.kt` maps window id to package, learned from root reads and `TYPE_WINDOW_STATE_CHANGED.windowId`, and pruned in the same pass. The fallback path now keeps an opaque full-screen cover. | NOT TESTED |
| D2 | Reopening from Recents exposes content | A 0:16–0:17 | Same as D1. In addition, BlockActivity is a background start, and HyperOS defers or refuses it unless "Display pop-up windows while running in the background" is allowed. The block at 0:18 was most likely allowed only because MinuteMine had just been in the foreground. | Covers come from identity, not from the activity start. Launch backoff (0.5 s → 8 s) applies while the cover holds the screen. The OEM guide lists the pop-up permission. | NOT TESTED |
| D3 | Floating YouTube windows stay visible | (not in these recordings) | The planner already covers every visible fragment. A floating window with an unreadable root had the same null-identity gap as D1. | WindowIdentity also covers floating and PiP windows by id. | NOT TESTED |
| D4 | Floating blocker stays over Recents after the target has gone | (not in these recordings) | Covers are keyed by window id and rebuilt every pass. The fallback path could reuse a stale package. | Fallback resolves `activePkg` or the latest state-change package. Recents and the launcher are exempt, so any cover is removed in that pass. | NOT TESTED |
| D5 | WhatsApp briefly accessible during Sleep | B 0:05.5 | Same as D1: a null root on a tick pass removed the cover. | Same as D1. | NOT TESTED |
| D6 | App Finder / launcher components restricted during Sleep | B 0:08 | Sleep blocked every package that was not essential, including headless system components. Only the *default* HOME package was exempt. | Every installed HOME package is now exempt (manifest HOME `<queries>`). Sleep restricts only packages that have a launcher entry (`getLaunchIntentForPackage`). No blanket Xiaomi exemption was added. | NOT TESTED |
| D7 | Blocker screens alternate, disappear or reappear | B throughout | The D1 flicker loop, plus `startActivity(BlockActivity)` retried on every pass while HyperOS refused it. | D1 fix and launch backoff. | NOT TESTED |
| D8 | Task reminders arrive only as notifications | (owner report) | Expected Android behaviour: on Android 14+ a full-screen intent appears as a heads-up while the phone is unlocked and in use. HyperOS also hides banners unless Floating notifications is on. Separately, a real bug: reminder notification ids equalled `task.id`, so task #1 replaced or cancelled the foreground-service notification (id 1). | Own id range (`TaskNotifier.notificationId`). The OEM guide lists Floating notifications and Lock-screen notifications. There is no background launch and no Accessibility workaround. | NOT TESTED |
| D9 | Screenshot restriction needs validation | — | FLAG_SECURE is set on PinActivity before `super.onCreate`, and only there. | Unchanged; audit recorded. | NOT TESTED |
| D10 | Sleep can be weakened via the toggle without ten questions | (owner report) | The switch and Save wrote the UI prefs directly. Weaker settings only waited for the next night, so future nights were weakened without verification. | `sleep/SleepSettingsGate.kt` is the one domain gate. The switch stays ON and nothing is persisted until ten questions (4/4/2) and the final confirmation succeed. An exact payload and a base fingerprint prevent stale approvals. | NOT TESTED |

## Not yet determined (needs the phone)

- Whether the Instagram in recording A is the Dual App clone. That decides whether D1 is mainly transient or permanent null roots. Both are handled.
- Which package "App finder" is. The fix does not depend on knowing it.
- Whether HyperOS rebinds the accessibility service after "Clear all" (§16). Commands for this are in `FINAL_REGRESSION_TEST_RESULTS.md`.
