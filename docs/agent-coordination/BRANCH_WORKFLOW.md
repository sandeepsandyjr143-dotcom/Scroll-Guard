# Branch workflow (from 2026-12-30)

The repository has exactly three branches and no tags.

| Branch | What it is | Rules |
|---|---|---|
| `main` | The production app (MinuteMine Personal, `com.sahix.minutemine`). Every Play upload is built from here. CI runs on every push. | Only fast-forwards from `dev`, after the full gate passes. Never commit to it directly, and never force-push. |
| `dev` | The working branch. All new work lands here first. | Run the gate before merging to `main`. Never force-push. |
| `family` | Archived Family Mode code (5cef25c). It is not built or released. | Never merge it into `dev` or `main`. Restore steps are in docs/release/FAMILY_BACKUP_AND_RESTORE.md. |

## Releasing
```
# on dev, after the gate passes (clean, tests, lint, assemble, bundle)
git push mine dev
git push mine dev:main      # fast-forward only; it is rejected if main has moved
```
Do not push a `v*` tag until the signing key is configured as a GitHub secret. A `v*` tag starts CI's signed-release job.

## Two agents, one working branch
Git lets a branch be checked out in only one folder at a time.
- `MinuteMine-p0` (Claude) has `dev` checked out.
- `MinuteMine-ui` (Antigravity) is detached at `dev`'s commit. Before starting work, Antigravity runs:
  ```
  git fetch mine
  git switch -c ui/<short-task-name> mine/dev
  ```
  It commits there and pushes `ui/<short-task-name>`. Claude merges that into `dev` after the gate and then deletes the branch. Short-lived `ui/*` branches are the only exception to "three branches".

## Old refs
- Everything removed in the cleanup is listed with its commit in BRANCH_CLEANUP_2026-12-30.md.
- Deleted tags have offline copies in `C:\Users\prabh\Downloads\MinuteMine_Backups\`:
  - `minutemine-family-archive-v1.bundle`
  - `minutemine-pre-hardening-20261224.bundle`
  - `minutemine-pre-rc-20261228.bundle`
  - `old-scrollguard-archive-tags-2026-12-30.bundle`: the 3 old `archive/sg-*` tags, whose 10 commits are in no branch.
