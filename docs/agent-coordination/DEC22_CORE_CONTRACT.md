# DEC22 core ↔ UI contract (Claude core → Antigravity UI)

Branch `feature/mm-core-dec22`. Core owns behaviour; UI owns layout, copy and styling. Anything
below may be restyled freely; only the calls and states are fixed.

## App selection and per-app rules (§2–§4)
- `AppRulesRepository.personalPackages(ctx): Set<String>`: the apps that count as "selected".
- `AppRulesRepository.applySelection(ctx, selected: Map<pkg,label>, newAppRule: AppRule.UsageCycle): SelectionResult`.
  One transaction. Report `added`, `removed`, `keptWhileBlocking` and `failure` exactly; never say "protected" without `ok`.
- `AppPickerActivity` is the only Choose apps screen (setup and Home). It has a draft selection, one Continue button
  (`btnPickerContinue`) and one limits dialog, then opens `MainActivity` with `EXTRA_OPEN_APPS_TAB`.
- Each app has at most one personal rule. Saving another type replaces the old one. Switch off = `disablePersonalRules`.
- Gentle/Nuclear is hidden. The legacy Focus list is migrated once into per-app cycles (`migrateLegacyFocusApps`).

## Tasks (§7)
- New state `TaskStatus.DELIVERY_FAILED` ("reminder not shown"). Treat it like Overdue: it can be acknowledged or snoozed.
- `TaskRepository.deliver(id, revision)` is the alarm path. Every snooze UI uses `SnoozePicker.show`.
- Swipe acknowledge moves the task to IN_PROGRESS only. Completion is always an explicit user action. Success UI only on a non-null result.

## Family (§8)
- `SyncEngine.writeAppPolicies` and `applyParentSelection` write atomically (one WriteBatch).
- `SyncHealth.read(ctx, op)` / `allHealthy(ctx)`: show real sync health. "Synced" only when `allHealthy`.
- Hybrid "internet fallback" for nearby families is disabled (no route exists). Do not re-enable it in UI.
- `firestore.rules` adds a `deletingAt` marker (not deployed; needs owner approval).

## Addendum — DEC22 critical core fixes (branch feature/mm-core-p0)

Authoritative contracts for the UI. UI must not re-implement these decisions.

### Commitment verification (P0 bypass fix)
- Default ON for a fresh install; an explicitly stored choice is kept (`CommitmentSettings.mode`).
- Any write that weakens a stored PERSONAL rule returns `RuleWriteResult.RequiresVerification`
  (removal, more allowance, shorter cooldown, type swap), blocking or not. Tightening is free.
- Launch `PinActivity.intentFor(ctx, op)` with the operation that carries the change:
  `DisablePersonalRule(pkg)`, `LoosenPersonalRule(pkg, appName, rule)`,
  `DeselectPersonalApps(pkgs)` (Choose apps → `SelectionResult.keptPendingVerification`),
  `TurnOffVerification` (Settings, when `setMode(OFF)` is refused).
- PinActivity applies the change itself on "Confirm change", exactly once. Result: `RESULT_OK` +
  `EXTRA_APPLIED` (true/false) + `EXTRA_ERROR`. Callers only refresh. Keep my limit / Back /
  Continue Focusing cancel, also after all five answers; nothing is applied later.
- Statuses: IN_PROGRESS → COMPLETED (final screen) → AUTHORIZED (Confirm) → executed.
- Questions: exactly 5 — 2 maths (two different operations), 2 logic, 1 general knowledge,
  shuffled, 4 options, one at a time. `Question.format` includes LOGIC_CHOICE / LOGIC_SEQUENCE.

### Task reminders
- `TaskAttention.state(ctx, task)` → `TaskReminderState(taskId, title, notes, scheduledAt, status,
  mode, actions: {START_NOW, SNOOZE, COMPLETE}, capability: FULL_SCREEN | HEADS_UP | NOTIFICATIONS_OFF)`.
- Swipe control = COMPLETE (never snooze). Start now = acknowledge. Remind me later = snooze.
- `TaskAttention.fullScreenSettings(ctx)` returns the Android 14+ settings intent or null.

### Uninstall protection
- `UninstallProtection.status(ctx)`: UNSUPPORTED, DISABLED (Personal), AUTHORIZATION_REQUIRED,
  ENABLED (only when Android reports it), FAILED, RECOVERY_REQUIRED.
- `activationIntent(ctx, explanation)` is non-null only on a family-managed device; after the
  consent screen call `recordActivationOutcome(ctx)`.
