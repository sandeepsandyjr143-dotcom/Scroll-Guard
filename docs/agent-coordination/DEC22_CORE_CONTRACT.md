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
