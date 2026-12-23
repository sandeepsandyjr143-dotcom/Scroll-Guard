# Battery and performance audit: Personal Edition

This is a code audit. **No battery percentages are claimed**, because none have been measured on hardware. Measuring is a device-pending task.

## What runs, and when
| Component | Wakeups | Notes |
|---|---|---|
| Accessibility service tick | 1 s only while needed (`TickPolicy`), otherwise a 15 s heartbeat | "Needed" means a tracked app is in front, a focus session is running, a cover is showing, a Sleep night or morning phase is active, or a night starts within 16 s |
| Sleep Mode | none of its own | Evaluated inside the existing enforcement pass. The night is persisted only when it changes; a heartbeat timestamp is written at most once a minute |
| One More Minute | none | Runs only when a genuine reopening episode starts. One Room write per attempt |
| Bedtime reminder | 1 alarm per night | Exact only if the user granted exact alarms, otherwise inexact |
| Informational notifications | none of their own | Checked on the existing tick at most every 5 minutes |
| Focus-session service | existing | The notification is re-posted only on a phase, health or end-time change |
| Room writes | at most every 15 s, plus on transitions | Unchanged (`PERSIST_INTERVAL_MS`) |
| Removed | Firebase listeners, Firestore sync, Nearby advertising and scanning, Family WorkManager jobs | Network and radio work are gone entirely |

## Risks to check on the device
- During a Sleep night with the screen on, the tick runs at 1 s, the same rate as using a rule-tracked app.
- `SleepModeController.isEssential` caches the essential-app resolution for 10 minutes, so it is not resolved on every event.
- Measure with `dumpsys batterystats --charged com.scrollguard` over a real night before stating any numbers.
