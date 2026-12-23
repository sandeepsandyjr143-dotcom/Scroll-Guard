# One More Minute

The optional per-app reopening penalty. It is **off by default**.

Code:
- `AppCycleEngine.applyReopenPenalty`
- `omm/OneMoreMinute.kt`
- `engine/ReopenDetector.kt`
- `BlockerAccessibilityService.observeReopenings`
- `feedback/Haptics.kt`

## Behaviour
- The defaults:
  - +1 minute per attempt.
  - The first attempt in each cooldown is a warning only.
  - A cap of 15 minutes added per cooldown.
  - Vibration on.
- A penalty applies only to a running **personal usage-cycle cooldown**. It never applies to:
  - schedules or daily limits;
  - focus sessions, Sleep Mode or morning protection;
  - emergency apps, calls, SMS or system UI, which are never blocked anyway.
- The penalty extends the **current deadline**:
  - Elapsed time keeps counting, and the cooldown is never restarted.
  - Example: 2:20 left plus a penalty gives 3:20. It does not become 6:00, and the 5:00 cooldown does not start over.
- The penalty total and the attempt count live in the same `app_usage_state` row as the deadline (`penaltyAddedMs`, `penaltyAttempts`). They are written in one persist, so the two can never disagree. These columns were added in `MIGRATION_6_7`.
- Both values reset when the cooldown expires. If the cooldown is shortened, the earned penalty stays.
- After a reboot, the wall-clock deadline limit includes the penalty.

## Genuine reopening
- `ReopenDetector` tracks one **episode** per package. An episode begins when the package becomes visible while it is not already in an episode.
- An episode ends only on a genuine exit: the package is gone, and a real non-transient window (launcher, Recents or another app) is visible.
- These are transient and never count as an exit:
  - MinuteMine's own windows (blocker, cover, challenge);
  - System UI (notification shade, keyguard);
  - permission dialogs;
  - an empty or unknown window list;
  - the screen being off or locked.
- So none of these count as a second attempt: event bursts, rotation, the hand-off to the block screen, pulling down the shade, locking and unlocking, or resizing split-screen.
- Episodes are persisted (`mm_reopen`) and restored when the process restarts, so an attempt can't be replayed.
- No fixed debounce is involved.

## Commitment
- With commitment verification on, the penalty is **armed** when a cooldown starts.
- Switching One More Minute off then takes effect from the next cooldown, not the one already running. This closes the "disable penalty protections" bypass in section 20.

## Feedback
- Exactly one haptic per persisted attempt:
  - light on the warning;
  - medium double on a penalty;
  - a distinct pattern when the cap is reached.
- Every pattern is under 600 ms.
- Haptics are skipped when:
  - the device has no vibrator;
  - system touch feedback is off;
  - Do Not Disturb is filtering;
  - the ringer is silent;
  - the app's vibration setting is off.
- The block screen shows a "+M:SS" badge (300 ms animation, which follows the system animation scale) and a fresh reopening message (`PersonalMessages.REOPEN`).
- Not yet done: a 100-reopen physical test on the device.
