# Branch cleanup record (2026-12-30)

Every commit below is reachable from `main` (0773c80) — verified with `git rev-list --count 0773c80..<branch>` = 0 for all.
To restore any branch: `git branch <name> <sha>`.

## Local branches before cleanup
```
5cef25c archive/minutemine-combined
5cef25c archive/minutemine-combined-before-personal
b30e70e backup/pre-hardening-20261224
278201c backup/pre-rc-20261228
fcf8644 backup/ui-personal-v2-20261224
08e6ca7 backup/ui-personal-v2-20261228
07a92f4 codex/mm-independent-validation
5cef25c feature/minutemine-family
b30e70e feature/minutemine-personal-sleep
f036959 feature/mm-core-dec22
e722234 feature/mm-core-p0
ba0acc0 feature/mm-final
0c2e704 feature/mm-hardening
93fff0f feature/mm-ui
78f7dbd feature/mm-ui-final-20261228
08e6ca7 feature/mm-ui-personal-v2
c55a211 feature/mm-ui-sleep
0773c80 hardening/final-production-20261224
b5d4793 integration/dec04-final
b98bad0 integration/mm-release
ecf5a5d integration/sg-release
0773c80 main
5cef25c release/minutemine-personal
5cef25c release/mm-rc1
8082211 trial/dec04-integration
```
## Remote `mine` branches before cleanup
```
0773c80 mine
5cef25c mine/archive/minutemine-combined
5cef25c mine/archive/minutemine-combined-before-personal
b30e70e mine/backup/pre-hardening-20261224
278201c mine/backup/pre-rc-20261228
fcf8644 mine/backup/ui-personal-v2-20261224
5cef25c mine/feature/minutemine-family
b30e70e mine/feature/minutemine-personal-sleep
f036959 mine/feature/mm-core-dec22
e722234 mine/feature/mm-core-p0
ba0acc0 mine/feature/mm-final
93fff0f mine/feature/mm-ui
78f7dbd mine/feature/mm-ui-final-20261228
08e6ca7 mine/feature/mm-ui-personal-v2
0773c80 mine/hardening/final-production-20261224
5515d85 mine/integration/mm-release
58ab20f mine/integration/sg-release
0773c80 mine/main
0773c80 mine/release/minutemine-personal
5cef25c mine/release/mm-rc1
```
## Remote `origin` (csharikrishna/ScrollGuard, not ours; remote removed locally, nothing deleted there)
```
0d3740e origin
0d3740e origin/main
```
## Worktrees before cleanup
```
C:/Users/prabh/Downloads/ScrollGuard-main/ScrollGuard-main              0773c80 [main]
C:/Users/prabh/Downloads/MinuteMine-ui                                  78f7dbd [feature/mm-ui-final-20261228]
C:/Users/prabh/Downloads/ScrollGuard-main/MinuteMine-codex              07a92f4 [codex/mm-independent-validation]
C:/Users/prabh/Downloads/ScrollGuard-main/MinuteMine-core               f036959 [feature/mm-core-dec22]
C:/Users/prabh/Downloads/ScrollGuard-main/MinuteMine-final              ba0acc0 [feature/mm-final]
C:/Users/prabh/Downloads/ScrollGuard-main/MinuteMine-integration        b98bad0 [integration/mm-release]
C:/Users/prabh/Downloads/ScrollGuard-main/MinuteMine-p0                 0773c80 [hardening/final-production-20261224]
C:/Users/prabh/Downloads/ScrollGuard-main/ScrollGuard-baseline          0d3740e (detached HEAD)
C:/Users/prabh/Downloads/ScrollGuard-main/ScrollGuard-hardening         0c2e704 [feature/mm-hardening]
C:/Users/prabh/Downloads/ScrollGuard-main/ScrollGuard-integration       ecf5a5d [integration/sg-release]
C:/Users/prabh/Downloads/ScrollGuard-main/ScrollGuard-trial-integration b5d4793 [integration/dec04-final]
```

## Second step (same day): three branches, no tags
- `feature/minutemine-family` was renamed to `family` (5cef25c).
- `dev` was created at main 0f88150 as the single working branch.
- `feature/mm-ui-final-20261228` (78f7dbd, contained in main) was deleted. Antigravity's worktree was detached at `dev`, then attached to `agent/antigravity` the same day; see AGENTS.md.
- Tags deleted:
  - `minutemine-family-archive-v1` (5cef25c), `minutemine-pre-hardening-20261224` (b30e70e), `minutemine-pre-rc-20261228` (278201c): all in main history, and each also has an offline bundle.
  - `archive/sg-core-local` (cdc8a7d), `archive/sg-ui-local` (bce5723), `archive/sg-ui-remote` (42fa038): 10 old ScrollGuard commits not in any branch. Saved first in `MinuteMine_Backups/old-scrollguard-archive-tags-2026-12-30.bundle` (verified complete with `git bundle verify`).
