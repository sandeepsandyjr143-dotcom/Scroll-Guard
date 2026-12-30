# MinuteMine documentation

These are the current documents only. Branch and working rules are in [`../AGENTS.md`](../AGENTS.md).

## Release (Google Play 1.0)
| Document | Use it for |
|---|---|
| [release/MINUTEMINE_FINAL_RELEASE_AUDIT.md](release/MINUTEMINE_FINAL_RELEASE_AUDIT.md) | What was verified, what was fixed, what is still open, and the device test list. **Start here.** |
| [release/PLAY_CONSOLE_SUBMISSION_GUIDE.md](release/PLAY_CONSOLE_SUBMISSION_GUIDE.md) | Step-by-step answers for every Play Console form (Data safety, Accessibility, foreground service, Health). |
| [release/PLAY_STORE_LISTING.md](release/PLAY_STORE_LISTING.md) | Listing text, release notes, screenshot captions, closed-testing instructions. |
| [release/MINUTEMINE_1_0_RELEASE_REPORT.md](release/MINUTEMINE_1_0_RELEASE_REPORT.md) | The Sahix 1.0 conversion: app ID, Family removal, website, data deletion, backup rules. |
| [release/TASK_REMINDER_PERMISSIONS.md](release/TASK_REMINDER_PERMISSIONS.md) | Why attention reminders use exact alarms and `SYSTEM_ALERT_WINDOW`, and the Play policy for them. |
| [release/FAMILY_BACKUP_AND_RESTORE.md](release/FAMILY_BACKUP_AND_RESTORE.md) | Where the removed Family Mode code is kept and how to restore it. |

## Architecture (how the engine works)
| Document | Topic |
|---|---|
| [architecture/POLICY_PRECEDENCE.md](architecture/POLICY_PRECEDENCE.md) | Which rule wins when Focus, app limits and Sleep overlap. |
| [architecture/ONE_MORE_MINUTE.md](architecture/ONE_MORE_MINUTE.md) | The optional reopening penalty (off by default) and reopen detection. |
| [architecture/SLEEP_MODE.md](architecture/SLEEP_MODE.md) | Sleep Mode nights, morning protection and the report. |
| [architecture/FREE_TIME_WALLET.md](architecture/FREE_TIME_WALLET.md) | The shared free-time allowance during a Sleep night. |
| [architecture/NOTIFICATIONS.md](architecture/NOTIFICATIONS.md) | Notification channels and when each one fires. |
| [architecture/SLEEP_UI_CONTRACT.md](architecture/SLEEP_UI_CONTRACT.md), [architecture/PERSONAL_UI_CONTRACT.md](architecture/PERSONAL_UI_CONTRACT.md) | The preference keys and intent extras shared by the Sleep UI and the engine. |

## UI
[ui/FINAL_SCREEN_INVENTORY.md](ui/FINAL_SCREEN_INVENTORY.md) lists every screen. Also in `ui/`:
- OEM guide assets
- responsive-layout checks
- the Personal Edition UI
- the Sleep Mode design system

## Branding
[branding/MINUTEMINE_BRAND_GUIDELINES.md](branding/MINUTEMINE_BRAND_GUIDELINES.md) and
[branding/MINUTEMINE_ASSET_INVENTORY.md](branding/MINUTEMINE_ASSET_INVENTORY.md).

## History
- [history/BRANCH_CLEANUP_2026-12-30.md](history/BRANCH_CLEANUP_2026-12-30.md): every branch,
  tag and worktree removed, with its commit, so any of them can be restored.
- [history/DOCS_CLEANUP_2026-12-30.md](history/DOCS_CLEANUP_2026-12-30.md): the 130 out-of-date
  documents removed, and how to read or restore them.

## Keeping this folder clean
- Update the existing document instead of adding `FINAL_`, `_V2` or dated copies.
- Put a new document in the folder that matches its topic and add it to this index.
- Agent hand-off notes belong in the commit message or the conversation, not in `docs/`.
