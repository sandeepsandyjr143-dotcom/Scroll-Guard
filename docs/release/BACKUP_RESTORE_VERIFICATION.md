# Backup and restore verification: pre-hardening, 2026-12-24

## Refs created (nothing existing was moved or overwritten)

| Ref | Points to | Purpose |
|---|---|---|
| branch `backup/pre-hardening-20261224` | `b30e70e14e35dd4ec35ad0b92b57f83b6ab82c3b` | Personal head before hardening |
| tag `minutemine-pre-hardening-20261224` (annotated) | `b30e70e` | Same, immutable |
| branch `backup/ui-personal-v2-20261224` | `fcf86440b47f78099bf899fdd64f8c99434289cc` | Antigravity's local, unpushed UI commit, preserved |
| branch `hardening/final-production-20261224` | `b30e70e` + merge of `fcf8644` + hardening commits | Work branch |

The existing archive refs were left untouched: `archive/minutemine-combined`, `archive/minutemine-combined-before-personal`, `feature/minutemine-family`, `release/minutemine-personal` and tag `minutemine-family-archive-v1` (all at `5cef25c`).

## Offline bundle

- File: `C:\Users\prabh\Downloads\MinuteMine_Backups\minutemine-pre-hardening-20261224.bundle` (outside the repository).
- Contents: `backup/pre-hardening-20261224`, `backup/ui-personal-v2-20261224`, the tag `minutemine-pre-hardening-20261224`, `main` and `feature/minutemine-personal-sleep`.
- SHA-256: `82bd979d827b4ba14e277ac6aebff486de8645be6223e7e3c3928ed4945f365f`.
- `git bundle verify` passed.
- Restore test: `git clone <bundle> -b backup/pre-hardening-20261224` into a scratch directory. HEAD was `b30e70e14e35…` and `backup/ui-personal-v2-20261224` was `fcf86440b47f…`. Both match.

The earlier Family archive bundle (`minutemine-family-archive-v1.bundle`, sha256 `77075af7…8c55`, verified on 2026-12-23) was not modified.

## Why `release/minutemine-personal` points at the combined release

`release/minutemine-personal` was created on 2026-12-23 in the same backup step as the archive refs. All five refs were placed on `5cef25c`, the last combined (Personal + Family) commit, before Family was removed in `609dd66`. That made it a snapshot of the starting point, not a release branch. It contains Family code and **must not be released**.

It was not moved, because the rule is never to overwrite existing branches. The Personal release candidate is `hardening/final-production-20261224`, through its pull request into `main`. Once the owner approves, the misleading name can be fixed by creating a new branch such as `release/minutemine-personal-1.0`. Deleting or renaming the old one is the owner's decision.
