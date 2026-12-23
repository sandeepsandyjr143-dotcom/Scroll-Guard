# Free Time Wallet

- There is **one balance per night**, shared across every sleep-restricted app. The default is 10 minutes; the range is 0–60, and 0 means a strict night.
- Time is deducted only when all of these are true:
  1. The user chose **"Use my free time"** on the block screen for that package. This sends a non-exported, package-scoped broadcast.
  2. That package is really in the foreground with the screen on and unlocked. Time is measured by `ForegroundAccountant` in 1-second ticks.
  3. The night is in its `SLEEP` phase and the package is not essential or user-allowed.
- Nothing is deducted with the screen off, on the lock screen, in essential apps, on the launcher, on the block screen, or during a challenge.
- The grant ends on screen-off, on lock, or when another real app comes to the front. MinuteMine's own screens and the notification shade do not end it.
- **No double counting**: each foreground span is credited once (`ForegroundAccountant`), and the wallet is clamped at the allowance, so the balance never goes negative.
- **Persistence**: the balance survives midnight, Recent Apps, process death and reboot, because it is stored in `mm_sleep_core` with commit().
- **Reset**: the balance resets only when a genuinely new night starts. Unused time never carries over. Re-labelling a night (a schedule edit or time-zone change) keeps the balance.
- **Exhaustion**: when the balance reaches 0 the grant ends, and the next pass (within 1 s) blocks again. The block screen then gets `remaining_min = 0`, which shows the exhausted state.
- **Tests**: `SleepScheduleTest` covers survival across reload and midnight, a fresh wallet with no carry-over, re-labelling, never going negative, spending only during sleep, zero allowance, the shared wallet, and that free time cannot lift a personal rule.
