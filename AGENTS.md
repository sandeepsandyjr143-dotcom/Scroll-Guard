# Instructions for AI agents working on MinuteMine

Read this file before you change anything. It applies to every agent (Claude, Antigravity, Codex
or any other) and to people working the same way.

## Branches

| Branch | What it is | Who writes to it |
|---|---|---|
| `main` | Production. Every Play upload is built from here. | Nobody commits directly. It only fast-forwards from `dev` after the full gate passes. |
| `dev` | Integration. Finished agent work is merged here and tested together. | The integrator (Claude or the owner). |
| `agent/<name>` | One working branch per agent: `agent/claude`, `agent/antigravity`, `agent/codex`. | Only the agent it is named after. |
| `family` | Archived Family Mode code. Not built or released. | Nobody. Never merge it into `dev` or `main`. |

There are no other branches and no tags. A new agent gets `agent/<its-name>`, created from `dev` the
first time it works here. Do not create task branches, `ui/*` branches or tags.

### Worktrees (one folder per agent, because git allows a branch in only one folder at a time)
- `Downloads\ScrollGuard-main\ScrollGuard-main`: `main` (the owner's checkout)
- `Downloads\ScrollGuard-main\MinuteMine-p0`: `agent/claude`
- `Downloads\MinuteMine-ui`: `agent/antigravity`
- Codex: make its own worktree on `agent/codex` when it is next used.

### Starting work
```
git fetch mine
git switch agent/<name>                   # first time only: git switch -c agent/<name> mine/dev
git merge --ff-only mine/dev              # bring in everything already merged
```
If `--ff-only` refuses, your branch holds work that is not in `dev` yet. Run `git merge mine/dev`
and resolve any conflicts by reading both sides. Never resolve them blindly.

### Finishing work
1. Run the gate (below) or at least the unit tests for what you touched, and say which one you ran.
2. Commit on `agent/<name>` and run `git push mine agent/<name>`.
3. Tell the owner what changed, what you tested and what you did not test.

### Integrating into `dev` (Claude or the owner)
```
git fetch mine
git switch dev && git merge --ff-only mine/dev
git merge --no-ff mine/agent/<name>       # read every conflict; never pick a side blindly
# run the full gate
git push mine dev
git switch agent/claude && git merge --ff-only dev
```

### Releasing to `main`
```
git push mine dev:main                    # fast-forward only; rejected if main has moved
```
Do not push a `v*` tag. A `v*` tag starts CI's signed-release job, which needs the upload key as
GitHub secrets, and that is not set up.

## The gate
JDK 17. It takes about an hour, so run it in the background:
```
./gradlew --offline --continue clean testDebugUnitTest testReleaseUnitTest lintDebug lintRelease assembleDebug assembleRelease bundleRelease
```
A pass means `BUILD SUCCESSFUL`, 0 test failures and 0 lint errors. CI (`.github/workflows/android-ci.yml`)
runs the same tasks on pushes to `main`, `dev` and `agent/**`.

## Rules that are not negotiable
- Never force-push. Never rewrite pushed history. Never `git reset --hard` a shared branch.
- Never commit to another agent's branch or edit files in another agent's worktree.
- Never commit secrets: `keystore.properties`, `*.jks`, `*.keystore`, any `.env*` file,
  `docs/website/.vercel/`. They are git-ignored; keep it that way.
- Never publish to Google Play, push a `v*` tag, accept a legal agreement or deploy the production
  website without the owner's explicit approval for that action.
- Never bring Family Mode, parental controls, Firebase, accounts or the `INTERNET` permission back.
  `ManifestPermissionsTest` fails if a removed permission returns.
- Never weaken a test to make it pass. Record device results as PASS, FAIL, BLOCKED or NOT TESTED.
  An emulator or a code read is not a physical-device test.
- Do not rename Kotlin packages or move classes declared in `AndroidManifest.xml`
  (activities, `BlockerAccessibilityService`, `TimerService`, receivers). Android identifies
  them by class name: moving the Accessibility service turns it off on every installed phone.
  The Room database class and its `app/schemas/` history are tied to `com.scrollguard.data`.
- Database changes need a real migration and a migration test. Never use a destructive migration.
- The Accessibility service reads only window bounds, the window type and the package name.
  Do not read screen text, and do not use the service to get around Android's background-launch
  or full-screen-intent limits.
- The phone, emergency, Settings and home-screen apps must never be blocked.

## Owner decisions already made
- `SYSTEM_ALERT_WINDOW` is used only for attention reminders, never for an overlay window
  (2026-12-27).
- The Sleep Mode challenge asks 10 questions (4/4/2). Every other challenge asks 5 (2/2/1)
  (2026-12-28).
- Application ID `com.sahix.minutemine`; Kotlin namespace `com.scrollguard`.

## Where things are
- `app/`: the Android app. Kotlin in `app/src/main/java/com/scrollguard/`; tests in `app/src/test/`.
- `docs/website/`: the public MinuteMine pages (Vercel project `sahix-minutemine`). The app links to
  them, and `PublicLinksTest` checks that every linked page exists here.
- `docs/`: current documentation only. Start at `docs/README.md`.
- `scripts/`: tools for the commitment-message library in `app/src/main/assets/motivation/`.
- `release-assets/`: Play Store icon and feature graphic.
- Old documents were removed on 2026-12-30 and remain in git history; see
  `docs/history/DOCS_CLEANUP_2026-12-30.md`.
