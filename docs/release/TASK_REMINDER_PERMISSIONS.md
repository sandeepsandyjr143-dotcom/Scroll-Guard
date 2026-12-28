# Attention reminders: permissions and Play policy (brief P2-F)

Updated 2026-12-28. The Android statements below come from the Android developer pages read on 2026-12-24 and 2026-12-28 ("Restrictions on starting activities from the background" and "Android 15 behavior changes"). This note is not legal advice and does not guarantee Play approval.

## What the owner asked for

On 2026-12-27 the owner asked that an attention task should block the screen until it is swiped. A heads-up notification is not enough.

## How it works now

| Path | Android mechanism | Used when |
|---|---|---|
| Blocking screen over other apps | User-granted **Display over other apps** (`SYSTEM_ALERT_WINDOW`). Android's background-start page lists this as an exemption: "The app has the SYSTEM_ALERT_WINDOW permission granted by the user." | The permission is granted, no call is active, and the user is not on a protected screen |
| Full screen over the lock screen or with the screen off | `USE_FULL_SCREEN_INTENT` on the notification | Android allows it. On Android 14+ this is special access, which Play revokes at install for apps that are not calling or alarm apps; the user can grant it under `ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT` |
| Heads-up notification | High-importance channel `personal_tasks_attention` | Always posted; it is the record of the reminder and the fallback |

Rules MinuteMine follows:
- The reminder is an ordinary activity (`TaskReminderActivity`). MinuteMine does **not** draw any `TYPE_APPLICATION_OVERLAY` window. A test (`ManifestPermissionsTest`) fails the build if overlay window types appear in the sources.
- Accessibility is **not** used to launch or show reminders.
- Back is ignored while the reminder is due. Home, Recents, the notification shade, phone calls, Settings, permission screens and emergency calls always stay reachable:
  - nothing is launched during a call;
  - nothing returns over the dialer, Settings, permission controller, Xiaomi Security, emergency or system UI.
- If the user leaves the reminder, it returns at most five times per delivery (after 5, 15, 30, 60 and 120 s). The user can turn this off with `setResurfaceEnabled`.
- `startActivity()` succeeding does not prove the screen appeared. MinuteMine records a launch as confirmed only when the screen actually resumes. When it does not (for example, HyperOS blocks background pop-ups by default), the readiness state shows BLOCKED_BY_SYSTEM and offers the vendor setting.

## Play Console

- Neither permission has a Play declaration form. Both are special access that the user grants in Android settings.
- The store listing and the in-app permission dialog must say plainly that attention tasks open a full-screen reminder over other apps, and that this needs "Display over other apps". The existing dialog `task_block_body` does this.
- Full-screen intent: Play's rule targets apps whose core function is calling or alarms. MinuteMine does not claim that use. It asks the user to grant the access instead, and falls back to the heads-up notification when the access is denied.
- **Owner decision still open:** whether to keep `SYSTEM_ALERT_WINDOW` in the Play build. Keeping it delivers the requested blocking. Removing it leaves full-screen (lock screen) plus heads-up only. Play may question an overlay permission in a focus app during review; that risk cannot be measured in advance.

## Not verified

- Behaviour on the POCO F6 (HyperOS) and on other OEMs: NOT TESTED on a device in this pass.
- Android 15 narrows the overlay exemption for starting **foreground services** (a visible overlay window is now required). MinuteMine does not start foreground services from reminders. Whether the activity-start exemption also needs a visible window is not stated on the pages read; the documentation lists it without that condition.
