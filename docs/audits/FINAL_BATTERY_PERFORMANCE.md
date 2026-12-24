# Final battery and performance audit (2026-12-24)

**No battery or timing measurements were taken. No device was connected.** The notes below come from reading the code only. Battery percentages are not estimated.

| Item | Cost | Notes |
|---|---|---|
| Tick | 1 s only while something tracked is in front, or while a cover or session is active; 15 s idle; no tick with the screen off | Unchanged (TickPolicy) |
| WindowIdentity | One HashMap put per state-change event; `retain` is O(windows) per pass | Negligible |
| Launch backoff | Fewer `startActivity` calls when HyperOS refuses background starts (it used to be one per pass) | Improvement |
| Sleep launchability | One `getLaunchIntentForPackage` per package, cached; cleared with the essential cache (`ESSENTIAL_CACHE_MS`) | Negligible |
| HOME exemption | `queryIntentActivities(HOME)` once per 60 s exempt-cache refresh | Negligible |
| Health alert | No longer re-alerts on every worker run | Fewer wake-ups and sounds |

## Device measurements still to take (owner phone)

- `adb shell dumpsys batterystats --reset`, then a normal day, then `dumpsys batterystats com.scrollguard`.
- Latency: `adb logcat -s SG-LAT` after 10 or more block episodes (median, P95 and max per stage).
- Wake-ups: `adb shell dumpsys alarm | grep com.scrollguard`.
