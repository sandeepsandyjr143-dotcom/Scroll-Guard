# Notifications

| Notification | Channel | Limits |
|---|---|---|
| Focus-session foreground service | `scrollguard_channel` (LOW) | One stable ID, `setOnlyAlertOnce`, re-posted only when its phase, health or end time changes. Never every second. |
| Task reminders | `personal_tasks_gentle` / `personal_tasks_attention` | **Never limited** by the budget. Follows the user's sound and vibration switches. One bounded double vibration per delivery. The tap opens the reminder screen. |
| Bedtime reminder | `mm_bedtime` (DEFAULT, silent, no vibration) | One alarm, for the next night only, re-planned on every settings change, boot, time or time-zone change. At most once per night. Removes itself at bedtime. |
| Protection warning | `AccessibilityHealthAlert` | Deduplicated. Technically required, so it is not budgeted. |
| Optional updates (morning summary, privacy & trust, daily motivation) | `mm_info` (LOW, silent, no vibration) | `NotificationPolicy`: see below. |

## The optional-updates budget
- Each of the three is OFF by default, and "Keep MinuteMine quiet" is ON by default.
- At most 1 per day (absolute maximum 2), at least 8 hours apart.
- Nothing during quiet hours (21:00–08:00) or during a Sleep night.
- History is persisted in `mm_notif_policy`.
- It is checked from the existing enforcement tick at most every 5 minutes, so it adds no alarms, workers or wakeups of its own.
- Privacy and trust wording (`TrustMessages`) is limited to facts verified in this build: no INTERNET permission, no account or analytics, Accessibility used only for the foreground app, local deletion available.

## Permission
- The notification permission is requested automatically **at most once**. After a denial, only the Setup guide row can ask again, and it opens system settings once Android stops showing its own prompt.

## Family notifications
- `LegacyFamilyCleanup` cancels notification 7401 ("managed by MinuteMine Family") once on upgrade and deletes its channel. The code that posted it no longer exists.
