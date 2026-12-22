# 28 — Rejection risks and prevention

| Risk | Likelihood | Prevention |
|---|---|---|
| Monitoring app not "exclusively" parental (combined build) | High | Ship Personal flavor first (03 option D); Family as separate app |
| Device Admin used to hinder uninstall | High (combined) / none (Personal, if removed) | Remove admin receiver from Play builds or justify; never advertise "can't be uninstalled" |
| Accessibility declaration/video missing or inconsistent | High if missing | 07 text + real video; disclosure in-app before settings |
| Privacy policy URL broken, geofenced or PDF | High if not hosted | Host `website/` on HTTPS, check it loads logged-out from another network |
| Account deletion URL missing/non-functional | High (combined) | `website/delete-account/` live; in-app button visible |
| Data safety mismatch with SDK behaviour | Medium | 11 answers; Personal flavor has no INTERNET |
| specialUse FGS rejected | Medium | TimerService runs only during a user-started focus session with an ongoing notification; declaration text in 16 |
| FSI declared as alarm app | Medium | Declare "not alarm/calling"; app requests the permission from the user |
| Exact alarm | Low | Uses SCHEDULE_EXACT_ALARM (user-granted) not USE_EXACT_ALARM; falls back to inexact |
| Store listing claims | Medium | 21 avoids 100 %/guarantee/E2EE claims |
| Reviewer cannot test Family | High (combined) | 22 instructions + reusable credentials |
| Closed testing not completed | Certain for new personal accounts | 23 |
| Wrong contact identity (ScrollGuard email) | Medium | Owner to confirm a MinuteMine support address (29) |
