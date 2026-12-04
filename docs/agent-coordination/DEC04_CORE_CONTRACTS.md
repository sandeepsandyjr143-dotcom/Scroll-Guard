# DEC04 core contracts (Claude Code → Antigravity, Codex)

Branch `feature/mm-hardening`. Every API below is implemented and unit-tested. Antigravity
owns all presentation. Codex owns onboarding and tasks/reminders. Do not re-derive any of this
state in UI code.

## 1. Focus Session — `com.scrollguard.session.FocusSessionController`

| Call | Returns | Notes |
|---|---|---|
| `snapshot(ctx)` | `Snapshot(active, phase, remainingSeconds, strictness, members, commitmentVerification)` | `members` = apps selected for the **global session**. These are not individual rules. |
| `members: StateFlow<Set<String>>` | observable session membership | |
| `requestEnd(ctx)` | `NotRunning` / `ConfirmOnly(remainingSeconds)` / `RequiresCommitment(remainingSeconds)` | No arithmetic unless the user opted in. |
| `end(ctx, CONFIRMED \| COMMITMENT_COMPLETED)` | `Ended` / `NotRunning` / `NotAuthorized` / `Failed(msg)` | Idempotent. Resets only the personal session. Individual rules and parent policy are untouched. |
| `setMember(ctx, pkg, member, force=false)` | `Saved` / `RequiresConfirmation` / `RequiresCommitment` / `Failed` | Adding always saves. Removing a member while a session runs needs confirmation, or the challenge if the user opted in. |

**Continue Focusing** = dismiss your UI. Do not call anything. The session and timer stay unchanged.

The current minimal UI is in `MainActivity.requestEndSession()` and `AppPickerActivity.onMembershipToggled()`. It uses MaterialAlertDialog and `core_*` strings. Antigravity: restyle freely, but keep the calls.

## 2. Per-app policy view — `com.scrollguard.rules.AppPolicyRepository`

`view(ctx, pkg): AppPolicyView` returns:

- `inFocusSession`
- `personalRules`
- `parentRules`
- `parentManaged`
- `decision`
- `currentlyBlocked`
- `activeRestrictions: Set<PolicyResolver.Source>` — `FOCUS_SESSION`, `PERSONAL_RULE` and/or `PARENT`, each blocking right now

`managedApps(ctx)` lists every package that is a session member or has any rule.

Use these for the unified picker and the Apps dashboard. The two must never be confused again: 326216/218 showed session members on a dashboard that only lists rules.

## 3. Rule writes — `AppRulesRepository`

- `disablePersonalRules(ctx, pkg, force)`: the editor's OFF switch. It removes **every** personal rule type and never touches parent rules.
- `setPersonalRule` / `removePersonalRule`: unchanged.
- `RequiresVerification` is returned only when a **personal** rule is blocking right now. Pass the operation to the host:

```kotlin
onLaunchVerification = { op: CommitmentOperation, onVerified -> ... }
```

The host shows a confirmation, or runs the challenge if the user opted in.

- After OFF, the dialog toasts which policy still blocks the app (`core_rule_off_still_focus` / `_parent`).
- Show `Saved` only after the call returns `Saved`. `Failed(message)` means nothing was written.

## 4. Voluntary commitment challenge — `com.scrollguard.commitment`

**Settings**

- `CommitmentSettings.isEnabled(ctx)` / `setEnabled(ctx, on)`.
- The default is **OFF**.
- `setEnabled(false)` returns `false` while a session is running.
- **Antigravity:** add the Settings switch with a plain-language disclosure. The challenge is behavioural friction, not security. It never applies to parent rules. Turning it off is possible whenever no session is running.

**Starting and finishing**

- Start with `startActivityForResult(PinActivity.intentFor(ctx, op))`.
- On `RESULT_OK`, call `CommitmentRepository.executeCompleted(ctx)`:
  - `Done` — END or REMOVE was executed.
  - `AuthorizedForCaller` — DISABLE or LOOSEN: save the held edit with `force = true`.
  - `AlreadyExecuted` — the operation was claimed earlier.
  - `NotCompleted` — the challenge did not finish.
- Claims are exactly-once.
- Call `executePendingIfAny(ctx)` in `onResume` (already in MainActivity).

**Observable state** (`ChallengeState`)

| Field | Meaning |
|---|---|
| `index`, `total` | question N of 5 |
| `current.expression` | the arithmetic question |
| `currentMessageId` | look up with `CommitmentRepository.message(ctx, id)` → `headline`, `support`, `category`, `tone`, `question` |
| `failures` | incorrect submissions so far |
| `retryUntilElapsed` | retry deadline (elapsedRealtime) |
| `status` | `IN_PROGRESS` / `COMPLETED` / `CANCELLED` / `EXPIRED` |
| `operation` | what completion authorizes |

Helper functions:

- `CommitmentChallenge.retrySecondsRemaining(state, elapsedRealtime)` — seconds left before the next submission is allowed.
- `CommitmentRepository.submit(ctx, state, answer)` — returns `Correct`, `Completed`, `Incorrect(failures, delay)`, `RetryLocked(seconds)` or `NotActive`.
- `CommitmentRepository.cancel(ctx, state)` — Continue Focusing.

**Rules the engine enforces**

- Exactly 2 additions, 2 subtractions and 1 multiplication, in random order. There are 14 question formats.
- One question per screen, with a new message per stage. No message repeats within a challenge.
- A wrong answer replaces the current question and its message. Completed stages stay completed.
- Retry delay after each failure: 0, 0, 10, 20 … 60 s. It never exceeds 60 s and locks submissions only, never the device.
- If the restriction ends on its own, `PinActivity` closes with `EXTRA_EXPIRED`.

**Accessible alternative**

Not implemented yet. Until it is, users who cannot do arithmetic keep the default confirm-only flow.

**Codex (onboarding)**

- To personalise messages, write a StringSet of tags to prefs `mm_onboarding`, key `profile_tags`.
- Allowed tags: `student`, `exam`, `professional`, `business`, `growth`, `screen_time`, `sleep`.
- Optional: users who skip onboarding still get the full library.
- Nothing is sent anywhere.

## 5. Enforcement latency trace

`BlockerAccessibilityService.trace` (an `EnforcementTrace`) records eight stages per block episode, in uptime ms.

- Debuggable builds log each episode, plus the median, P95 and max every 10 episodes: `adb logcat -s SG-LAT SG-WIN`.
- `BlockActivity.visibleFor` holds the package the block screen is currently resumed for.
- **Antigravity:** if you change `BlockActivity`, keep `reportFirstFrame()` in `onCreate`. The cover overlay is released only when that callback fires.

## 6. Shared resources touched (Core)

- `strings.xml`: new `core_end_session_*`, `core_continue_focusing`, `core_remove_from_session_*`, `core_rule_loosen_*`, `core_rule_off_still_*` and `core_challenge_*` strings.
- `activity_pin.xml`: added `tvChallengeProgress`, `tvChallengeHeadline` and `tvChallengeMessage`. Existing IDs are kept.
- No manifest, Gradle, Room schema or navigation change. The new DAO query `deleteRulesFor` does not change the schema.

## 7. Notification / alarm ownership (for Codex's tasks and reminders)

- **Core owns:**
  - the TimerService foreground notification and channel
  - the accessibility health alert
  - the BlockActivity / cover overlays
- **Codex owns:** its reminder channels, alarms and full-screen intents.
- A reminder must not:
  - call `TimerState` / `FocusSessionController` writes
  - touch `app_rules`
  - start `BlockActivity`
- To read focus state, use `FocusSessionController.snapshot(ctx)`.
- Exact alarms and `USE_FULL_SCREEN_INTENT` are manifest changes. Coordinate with Core before adding them.
