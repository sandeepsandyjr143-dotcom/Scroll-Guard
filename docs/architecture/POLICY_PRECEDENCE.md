# Policy precedence

`PolicyResolver.resolve` is the one evaluation path used by enforcement, the block screen and every status screen. All restrictions are combined as a union.

## Blocking sources
1. **Focus session** (`TimerState`).
2. **Personal rules** (`AppCycleEngine`): schedule, daily limit, usage cycle.
3. **Sleep Mode / morning protection** (`SleepModeController`, which uses `SleepPolicy`).

The reason reported is the one with the lowest ordinal, in this order:
1. `PERSONAL_SCHEDULE`
2. `PERSONAL_DAILY_LIMIT`
3. `PERSONAL_CYCLE_COOLDOWN`
4. `FOCUS_TIMER`
5. `MORNING_PROTECTION`
6. `SLEEP_MODE`

The unblock time is the **latest** of all active blocks, or none if any block has no end time.

Sleep ranks last, so when a rule also blocks, the screen explains the rule and never offers free time that couldn't help. Sleep free time removes only the Sleep restriction.

## Changing a limit vs. granting time (section 21)
- **Changing a configured limit:**
  - Raising it is a weakening, so it goes through verification or confirmation, then applies immediately.
  - Daily limit: raising it above today's usage makes the app available for the difference.
  - Usage cycle: raising the allowance during a cooldown ends that cooldown, and the app is available for exactly the difference. After that much measured use, the cooldown starts again.
  - Re-saving the same values changes nothing.
  - Shortening a cooldown shortens the one running. Lengthening it never extends the one running.
- **Granting time:** the Personal Edition has no separate "extra time" grant for rules. Sleep free time is the only grant, and it applies only to Sleep.
- **Zero:** Sleep supports a zero-minute free allowance, meaning a strict night. Personal rules have a 1-minute minimum (editor range 1–180 minutes), so there is no zero-minute rule.
