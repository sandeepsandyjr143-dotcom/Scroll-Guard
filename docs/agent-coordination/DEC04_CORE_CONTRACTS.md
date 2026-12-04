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
| `currentMessageId` | look up with `CommitmentRepository.message(ctx, id)` → `CommitmentMessage`: `headline`, `supportingMessage`, `categoryId`, `tone`, `reflectionQuestion` |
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

- `CommitmentRepository.acknowledge(ctx, state)` is the non-arithmetic path.
- The first call starts a 10 s reading pause (`ACK_DWELL_SECONDS`). A call after the pause advances one stage. After five stages the result is `Completed`, the same as the arithmetic path.
- **Antigravity:** offer it on the challenge screen as an equal choice ("I'd rather read than solve"), with a visible countdown. Don't hide it behind a settings switch.

**Messages (one library, one selector)**

- Asset: `assets/motivation/commitment_messages.jsonl` only. Model: `motivation/CommitmentMessage.kt`.
- Selection: `CommitmentMessageSelector` (in `MotivationRepository`). It is called for you by `CommitmentRepository`. Don't call it from UI code, and don't add another selector or another message file.
- Challenge contexts: `CommitmentChallenge.Contexts` (`end_focus_session`, `disable_app_rule`, `reduce_commitment`).
- Paired children get child-safe tones only.

**Codex (onboarding)**

- The selector reads Codex's prefs directly: file `minutemine_onboarding`, keys `profile` and `goals`, through `OnboardingPreferencesStore`. Codex needs to do nothing more.
- The old `mm_onboarding` / `profile_tags` contract is **withdrawn**.
- Skipped onboarding gets the full library. Nothing is sent anywhere.

## 5. Enforcement latency trace

`BlockerAccessibilityService.trace` (an `EnforcementTrace`) records eight stages per block episode, in uptime ms.

- Debuggable builds log each episode, plus the median, P95 and max every 10 episodes: `adb logcat -s SG-LAT SG-WIN`.
- `BlockActivity.visibleFor` holds the package the block screen is currently resumed for.
- **Antigravity:** if you change `BlockActivity`, keep `reportFirstFrame()` in `onCreate`. The cover overlay is released only when that callback fires.

## 6. Shared resources touched (Core)

- `strings.xml`: new `core_end_session_*`, `core_continue_focusing`, `core_remove_from_session_*`, `core_rule_loosen_*`, `core_rule_off_still_*` and `core_challenge_*` strings.
- `activity_pin.xml`: added `tvChallengeProgress`, `tvChallengeHeadline` and `tvChallengeMessage`. Existing IDs are kept.
- The new DAO query `deleteRulesFor` does not change the schema. Room 5→6 belongs to Codex.
- Manifest (Core):
  - `SYSTEM_ALERT_WINDOW` removed. **Do not re-add it.** `ManifestPermissionsTest` fails if it returns.
  - `FirebaseInitProvider` removed with `tools:node="remove"`.
- `MinuteMineApplication.onCreate`: `FirebaseGate.install(this)` must stay first. Do not add Firebase calls here.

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
- **Reviewed 2026-12-04:** Codex Tasks (`518ce06`…`b9a0a1e`) complies.
  - Only `SCHEDULE_EXACT_ALARM` is added; there is no full-screen intent.
  - Notification actions touch only `TaskRepository`.
  - Channels are separate, and recovery runs on IO.
  - Merged on `trial/dec04-integration` with two resolved conflicts.

## 8. Device-owner release and uninstall unblocking — `protection.OwnerReleaseGate`

- `OwnerReleaseGate.evaluate(ctx)` returns `ALLOWED`, `REFUSED_PAIRED_CHILD` or `REQUIRES_DEVICE_CREDENTIAL`.
- `UninstallProtection.releaseDeviceOwner()` and `setUninstallBlocked(ctx, false)` already refuse unless the result is `ALLOWED`.
- **Maths/commitment completion is never an input.**
- **Antigravity (required):**
  - Remove `RELEASE_DEVICE_OWNER` from the commitment flow in `SettingsActivity`.
  - Replace it with this sequence:
    1. Call `OwnerReleaseGate.prepare(ctx)`.
    2. Launch `KeyguardManager.createConfirmDeviceCredentialIntent(...)`.
    3. On `RESULT_OK`, call `UninstallProtection.releaseDeviceOwner()` within 30 s.
  - On `REFUSED_PAIRED_CHILD`, explain that the parent must remove the device from the family first.

## 9. Firebase access — `parental.FirebaseGate`

- Get Firestore and Auth only through `FirebaseGate.firestore()` / `auth()`. Never call `FirebaseFirestore.getInstance()` or `FirebaseApp.initializeApp` directly.
- Background or child-side remote work must first check `FirebaseGate.remoteAllowed(ctx)`:
  - REMOTE → yes
  - HYBRID → only with parent-authorized fallback
  - NEARBY_ONLY → no
- Hide remote-only UI (for example "Request more time" via the cloud) when it returns false.
- Do not add Analytics, Crashlytics or other diagnostics SDKs without owner approval.

## 10. Integration plan: one implementation per feature

| Feature | Single implementation | Owner | State |
|---|---|---|---|
| Core enforcement (covers, BlockActivity, handoff) | `BlockerAccessibilityService`, `WindowPlanner`, `BlockActivity` (`697d77b` + token `d397721`) | Claude | hardening |
| Policy resolver / sources | `AppRulesRepository`, `AppPolicyRepository`, `ParentalControlState` (parent precedence) | Claude | hardening |
| Protection status | `ProtectionStatusResolver` | Claude | hardening |
| Commitment engine | `commitment/CommitmentChallenge` + `CommitmentRepository` | Claude | hardening |
| Message library + selector | `motivation/CommitmentMessage.kt`, `CommitmentMessageSelector`, one JSONL | mm-ui model, Claude content | hardening |
| Onboarding | `onboarding/OnboardingRepository` | Codex | mm-ui → trial merge |
| Room Tasks + reminders | `tasks/*`, `TaskAlarmScheduler`, Room 6 | Codex | mm-ui → trial merge |
| Challenge, Settings, Tasks, onboarding screens | `PinActivity`, `SettingsActivity`, `TasksActivity`, `PersonalizationActivity` | Antigravity | rebind PinActivity to §4; Settings to §8 |
| Navigation | MainActivity menu (Tasks item from Codex) | Antigravity | trial merge |
| Manifest / permissions | Core reviews every change; no SAW, no full-screen intent | Claude | trial merge resolved |
| Family connectivity | `nearby/*` (LAN, BT Classic), `parental/*` behind `FirebaseGate` | Claude | hardening |
| Privacy controls | `FirebaseGate`, `allowBackup=false`, 7-day `UsageHistory` | Claude | hardening |

**Not to integrate** from mm-ui uncommitted work:

- `commitment/CommitmentChallengeEngine`, `CommitmentModels`, `MathQuestionGenerator` (a duplicate engine)
- `RELEASE_DEVICE_OWNER` in `SettingsActivity` (P0)

**Merge order for the integration owner:**

1. Merge `feature/mm-hardening`.
2. Merge Codex `b9a0a1e`, resolving as in `trial/dec04-integration` (`a275b2e`, plus `8082211`, which rebinds `dab0ff6`'s device-owner release button from `PinActivity.EXTRA_VERIFY_ONLY` to the §8 credential flow; without it the merge does not compile). The trial builds and passes 210 unit tests.
3. Merge Antigravity's rebinding of mm-ui `PinActivity` and Settings to §4 and §8.
4. Drop the duplicate engine files.
