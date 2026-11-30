# ScrollGuard Core API Contract

| | |
|---|---|
| Contract version | **1.1** (implemented on `feature/sg-core`) |
| Owner | Core Engineering (Claude Code), worktree `../ScrollGuard-core`, branch `feature/sg-core` |
| Baseline | `origin/main` @ `0d3740edb1f0fe9e3b1a05271a3e892010f7d3ff` |
| Readers | Antigravity (UI/UX). Read-only for Antigravity: propose changes in `docs/agent-coordination/UI_REQUESTS.md` on your own branch; Core applies them here and bumps the version. |
| Integration owner | Core (Claude Code) |

Status legend used below: **[stable]** = signature frozen for v1.x, only additive changes. **[provisional]** = may change before v1.1; Core will bump the version and list the diff in §14.

---

## 1. Architecture overview

```
           ┌─────────────────────── UI (Antigravity) ───────────────────────┐
           │ Activities / adapters / layouts — read StateFlows, call suspend│
           │ repository functions, never touch Room/Firestore/Services.     │
           └───────────────▲─────────────────────────────┬──────────────────┘
                           │ StateFlow (read)            │ suspend calls (write)
┌──────────────────────────┴─────────────────────────────▼──────────────────────────┐
│ Repositories (Core, UI-facing)                                                     │
│  rules.AppRulesRepository      apps.InstalledAppRepository     EnforcementHealth   │
│  parental.SyncEngine (parent-side writes, approval)                                │
└──────────────┬──────────────────────────────┬──────────────────────────────────────┘
               │                              │
┌──────────────▼──────────────┐   ┌───────────▼─────────────────────────────────────┐
│ engine.* (pure Kotlin)      │   │ Android runtime (Core-internal)                  │
│  AppCycleEngine             │◄──┤  BlockerAccessibilityService (foreground signal, │
│  ForegroundAccountant       │   │   block launch, live parental listener)          │
│  PolicyResolver             │   │  EnforcementCoordinator (owns engine instance,   │
│  TrustedClock               │   │   Room persistence, 1 s tick)                     │
│  AppRuleValidator           │   │  TimerService (personal Focus Timer only)        │
└─────────────────────────────┘   │  SyncWorker / BootReceiver / health worker       │
                                  └───────────┬──────────────────────────────────────┘
                                              │
                         Room (offline source of truth)  ◄──►  Firestore (parent config)
```

* **Enforcement never depends on any Activity being open.** All enforcement state lives in
  `EnforcementCoordinator` (process singleton) hydrated from Room, driven by
  `BlockerAccessibilityService`. Activities only display and edit.
* **Offline-first.** The latest successfully synced parent policy is persisted in Room and
  enforced with no network. Firestore is a transport, not a dependency of enforcement.
* **Two independent feature families**, both preserved:
  1. *Personal Focus Timer* (`TimerState` / `TimerService`) — global FREE → LOCKED ⇄ ALLOWED cycle
     over the user's monitored-app set. Behaviour unchanged except documented bug fixes (§12).
  2. *Per-app rules* (new) — independent counters per package; set by the user (PERSONAL) or by a
     paired parent (PARENT).

## 2. Timer state machines

### 2.1 Personal Focus Timer (existing, unchanged semantics) [stable]
`IDLE → FREE (wall-clock) → LOCKED (wall-clock, requires wall AND elapsed clocks) → ALLOWED
(usage-metered) → LOCKED → …` until reset via `PinActivity`. Read via `TimerState`
(`phase`, `getRemainingSeconds()`, `tickSignal`). UI must not write `TimerState` fields other
than through the existing MainActivity configuration paths.

### 2.2 Per-app usage cycle (new) [stable]
Per `(packageName, source)`:

```
          usage only while app is genuinely foreground (§6)
 ┌──────────────┐  cycleUsedMs >= usageAllowanceMs   ┌──────────────────────┐
 │  AVAILABLE   │ ─────────────────────────────────► │  COOLDOWN            │
 │ cycleUsedMs  │                                    │ ends at start+cooldown│
 │ accumulates  │ ◄───────────────────────────────── │ (elapsed time, not   │
 └──────────────┘  cooldown deadline passed:          │  usage)              │
                   cycleUsedMs = 0, cycleIndex++      └──────────────────────┘
```

* Closing the app pauses `cycleUsedMs`; it never decays with idle time.
* Cooldown is measured on the monotonic clock; across a reboot the persisted wall-clock deadline is
  used, clamped to `[0, cooldownMs]` so a clock change can never lengthen it beyond the configured
  value nor (within one boot) shorten it.
* Worked example (acceptance test `AppCycleEngineTest.youtubeScenario`): YouTube 10 min / 2 min.
  Use 4 min → close → wait 1 h → remaining = 6 min → use 6 min → blocked, cooldown 2 min elapsed
  → available again with a fresh 10 min.

## 3. Per-app rule types [stable]

```kotlin
package com.scrollguard.engine

enum class RuleSource { PARENT, PERSONAL }

sealed class AppRule {
    /** Repeating cycle: use [usageAllowanceMs] of foreground time, then blocked for [cooldownMs]. */
    data class UsageCycle(val usageAllowanceMs: Long, val cooldownMs: Long) : AppRule()
    /** Cap of foreground time per local calendar day. */
    data class DailyAllowance(val allowanceMs: Long) : AppRule()
    /** Blocked while the local time is inside any window. */
    data class Schedule(val windows: List<ScheduleWindow>) : AppRule()
    /** Blocked unconditionally until removed. PARENT only. */
    object ImmediateBlock : AppRule()
}

/** Blocked window. [startMinute]/[endMinute] are minutes from local midnight, 0..1439.
 *  endMinute < startMinute means the window crosses midnight (it belongs to the start day). */
data class ScheduleWindow(val days: Set<java.time.DayOfWeek>, val startMinute: Int, val endMinute: Int)

data class SourcedRule(val source: RuleSource, val rule: AppRule)
```

Parent daily limits are the existing `parental_app_restrictions.allowanceSeconds` (synced
through `ParentalControlState`), now with a same-day bonus (§9). The engine's `DailyAllowance`
is used for PERSONAL daily limits.

### 3.1 Validation rules (`AppRuleValidator.validate(rule): List<RuleError>`) [stable]

| Rule | Constraint | Error |
|---|---|---|
| UsageCycle | `usageAllowanceMs` in 1 min..24 h | `USAGE_OUT_OF_RANGE` |
| UsageCycle | `cooldownMs` in 1 min..24 h | `COOLDOWN_OUT_OF_RANGE` |
| DailyAllowance | `allowanceMs` in 1 min..24 h | `ALLOWANCE_OUT_OF_RANGE` |
| Schedule | 1..14 windows | `TOO_MANY_WINDOWS` / `EMPTY_SCHEDULE` |
| ScheduleWindow | minutes in 0..1439, start ≠ end, `days` non-empty | `WINDOW_INVALID` |
| ImmediateBlock | source must be PARENT | `SOURCE_NOT_ALLOWED` |

Empty list = valid. UI should validate on input for feedback, but Core re-validates every write.

### 3.2 Policy precedence [stable]
All rules are restrictive; the effective result is the **union of restrictions**. When several
block at once, the reported reason is the first match in this order:

1. **Exempt packages** — never blocked: ScrollGuard itself, the current home launcher, System UI,
   Settings, package installer, dialer/emergency (`InstalledAppRepository.isExempt`).
2. PARENT `ImmediateBlock`
3. PARENT `Schedule`
4. PARENT daily limit (allowance + today's bonus)
5. PARENT `UsageCycle` cooldown
6. PERSONAL `Schedule`
7. PERSONAL `DailyAllowance`
8. PERSONAL `UsageCycle` cooldown
9. Personal Focus Timer LOCKED phase

Parent `globalEnabled = false` disables 2–5. Personal escape hatches (GENTLE dismiss grace,
daily emergency pass, math-puzzle reset) only ever affect 9 — never 2–8. Usage is not counted
for a package while it is blocked.

## 4. State models (UI-facing) [stable]

```kotlin
package com.scrollguard.engine

enum class BlockReason { PARENT_IMMEDIATE, PARENT_SCHEDULE, PARENT_DAILY_LIMIT, PARENT_CYCLE_COOLDOWN,
                         PERSONAL_SCHEDULE, PERSONAL_DAILY_LIMIT, PERSONAL_CYCLE_COOLDOWN, FOCUS_TIMER }

sealed class PolicyDecision {
    abstract val packageName: String
    data class Allowed(override val packageName: String) : PolicyDecision()
    data class Blocked(
        override val packageName: String,
        val reason: BlockReason,
        /** Wall-clock ms when the block is expected to lift; null = until rule changes / next day boundary unknown. */
        val unblockAtWallMs: Long?
    ) : PolicyDecision()
}

/** One row per package that has at least one per-app rule. */
data class AppRuleStatus(
    val packageName: String,
    val appName: String,
    val rules: List<SourcedRule>,
    /** Per-source cycle progress; absent if that source has no UsageCycle rule. */
    val cycles: List<CycleProgress>,
    /** PERSONAL daily usage today (ms); null if no PERSONAL daily rule. */
    val personalDailyUsedMs: Long?,
    val decision: PolicyDecision
)

data class CycleProgress(
    val source: RuleSource,
    val usedMs: Long,
    val allowanceMs: Long,
    val inCooldown: Boolean,
    val cooldownEndsAtWallMs: Long?,
    val cycleIndex: Int
) { val remainingMs: Long get() = if (inCooldown) 0 else (allowanceMs - usedMs).coerceAtLeast(0) }
```

```kotlin
package com.scrollguard.rules

enum class EnforcementLevel { ACTIVE, DEGRADED, INACTIVE }

data class EnforcementHealth(
    val level: EnforcementLevel,
    /** AccessibilityUtils.ProtectionState name — ACTIVE / DISABLED / DISABLED_MAY_BE_RESTRICTED / ENABLED_BUT_NOT_RUNNING */
    val accessibilityState: String,
    val overlayPermission: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val usageAccessGranted: Boolean,
    /** Wall-clock ms of the last successful parent-policy sync on a child device; null if not a paired child. */
    val lastPolicySyncWallMs: Long?,
    val isPairedChild: Boolean
)
```

`EnforcementLevel.ACTIVE` only when the accessibility service is enabled **and** connected.
UI must never claim protection is active unless `level == ACTIVE`.

## 5. UI-facing interfaces

### 5.1 `com.scrollguard.rules.AppRulesRepository` [stable]
```kotlin
object AppRulesRepository {
    fun init(context: Context)                                   // idempotent; call once in onCreate of any screen that reads it
    val appStatuses: StateFlow<List<AppRuleStatus>>              // refreshed ≤ 1 s while service runs; on every rule write
    val health: StateFlow<EnforcementHealth>                     // refreshed on refreshHealth() and every 5 s while service runs

    suspend fun setPersonalRule(context: Context, packageName: String, appName: String,
                                rule: AppRule, force: Boolean = false): RuleWriteResult
    suspend fun removePersonalRule(context: Context, packageName: String, ruleType: RuleType,
                                   force: Boolean = false): RuleWriteResult
    suspend fun getRules(packageName: String): List<SourcedRule>
    fun statusFor(packageName: String): AppRuleStatus?           // synchronous read of current snapshot
    fun refreshHealth(context: Context)
}

// RuleType lives in com.scrollguard.engine (AppRule.type)

sealed class RuleWriteResult {
    object Saved : RuleWriteResult()
    data class Invalid(val errors: List<RuleError>) : RuleWriteResult()
    /** Removing — or loosening (larger allowance / shorter cooldown) — a PERSONAL rule while it is
     *  blocking right now requires force=true; UI must gate force=true behind PinActivity.
     *  Tightening is always allowed. */
    object RequiresVerification : RuleWriteResult()
    data class Failed(val message: String) : RuleWriteResult()
}
```

Loading/error states: `appStatuses` starts as `emptyList()` until the first Room hydration (≤ a
few hundred ms after `init`). Writes never throw; they return `RuleWriteResult`. PARENT rules are
read-only from the child UI (they arrive via sync).

### 5.2 `com.scrollguard.apps.InstalledAppRepository` [stable]
```kotlin
data class InstalledApp(val packageName: String, val label: String, val isSystemApp: Boolean)

object InstalledAppRepository {
    /** Eligible, launchable apps for the current user/profile, sorted by label, excluding exempt packages.
     *  Runs PackageManager queries — call from Dispatchers.IO. */
    suspend fun getEligibleApps(context: Context): List<InstalledApp>
    fun loadIcon(context: Context, packageName: String): Drawable?   // null if not resolvable
    fun isExempt(context: Context, packageName: String): Boolean
}
```
Replace any ad-hoc `queryIntentActivities` / `AppDiscovery` usage in UI code with this. Icons
are loaded lazily per row (avoid holding hundreds of Drawables).

### 5.3 Parent-side (`com.scrollguard.parental.SyncEngine`) [stable]
```kotlin
suspend fun writeAppRestriction(familyId, packageName, label, enabled, allowanceSeconds): Result<Unit>  // existing, unchanged
suspend fun writeAppPolicy(familyId: String, policy: ParentAppPolicy): Result<Unit>                      // new, superset
suspend fun approveTimeRequest(familyId: String, requestId: String): Result<Unit>                        // new
suspend fun denyTimeRequest(familyId: String, requestId: String): Result<Unit>                           // new
suspend fun readChildCatalog(familyId: String): Result<List<Map<String, Any>>>                           // existing; now server-first

// package com.scrollguard.parental
data class ParentAppPolicy(
    val packageName: String,
    val label: String,
    val enabled: Boolean = true,
    val dailyLimitSeconds: Int?,            // null = no daily cap
    val cycle: AppRule.UsageCycle?,         // null = no cycle rule
    val schedule: AppRule.Schedule?,        // null = no schedule
    val blockNow: Boolean = false           // ImmediateBlock
)
```
`approveTimeRequest` grants the requested minutes **for today only** (bonus), writes the bonus
*before* flipping the request to `APPROVED`, and never changes the permanent daily allowance.

### 5.4 Block screen
`BlockActivity` is launched only by Core. Extras: `extra_blocked_package`, `extra_block_mode`
(`FOCUS_TIMER` | `PARENTAL_LIMIT` | `APP_RULE`), and for `APP_RULE` additionally
`extra_block_reason` (`BlockReason.name`) and `extra_unblock_at_wall_ms` (Long, -1 if unknown).
UI may restyle `activity_block.xml` freely but must keep these view IDs: `tvTimer`,
`progressTimer`, `tvMessage`, `tvSubMessage`, `btnEmergencyPass`, `btnRequestTime`,
`tvOverrideStatus`.

## 6. Foreground accounting rules (Core-internal, documented for UI expectations)

Counted: the focused, interactive app window while the screen is on and the keyguard is not
showing. Not counted: screen-off, lockscreen, ScrollGuard's own block screen, a package while it is
blocked, other apps, PiP/split-screen secondary panes (platform does not reliably expose which
pane the user is engaging with). Intervals are closed on every foreground change and flushed each
second; no interval is ever credited twice. A gap > 5 s between observations is credited only up
to 5 s unless corroborated (see §8). Usage persisted to Room at most every 15 s and on every
cycle transition.

## 7. StateFlow / repository contracts

* All `StateFlow`s are hot, conflated, main-safe to collect, never emit `null`.
* Collect with `repeatOnLifecycle(STARTED)`. Do not call `TimerState.load()` from new UI code.
* Repository `suspend` functions are main-safe (switch to IO internally).
* `appStatuses` ordering: blocked first, then by `appName`.

## 8. Offline behaviour & recovery

* Child enforcement uses Room-persisted policy; no network required after the first sync.
* Parent policy changes reach a child via (a) live Firestore listener while the service runs —
  attached whenever the device *becomes* a paired child, not only at service start, (b) on every
  ScrollGuard app open, (c) `SyncWorker` every ~15 min when online.
* Process death / reboot: usage state and cooldown deadlines are restored from Room; boot is
  detected with `Settings.Global.BOOT_COUNT` (fallback: wall−elapsed estimate).
* Clock tamper: within one boot all deadlines and day-boundaries use the monotonic clock
  (`TrustedClock`), so changing the wall clock or time has no effect until the next reboot.

## 9. Configuration update behaviour

* Rule edit while counting: existing `cycleUsedMs` is kept. If it already exceeds the new
  allowance, cooldown starts immediately. A shortened cooldown shortens an in-progress one; a
  lengthened cooldown does not extend one already running.
* Removing a rule deletes its counters.
* Parent bonus time (`bonusSeconds`, `bonusEpochDay`) applies only on that day.
* Daily counters reset at local midnight (`TrustedClock` day).

## 10. Ownership boundaries

| Area | Owner |
|---|---|
| `engine/**`, `rules/**`, `apps/**`, `data/**` (entities, DAOs, migrations, `app/schemas/**`) | Core |
| `TimerState`, `TimerService`, `BlockerAccessibilityService`, `BootReceiver`, `AdminReceiver`, `ParentalControlState`, `AccessibilityUtils`, `AccessibilityHealth*` | Core |
| `parental/SyncEngine`, `SyncWorker`, `PairingManager`, `ParentalAuthManager` | Core |
| `BlockActivity.kt` (logic) | Core — layout `activity_block.xml` is UI |
| `AndroidManifest.xml`, `app/build.gradle`, root Gradle files, `.github/workflows/**` | Core (UI requests changes via `UI_REQUESTS.md`) |
| `firestore.rules`, `firestore-tests/**`, `firebase.json` | Core |
| Room migrations — **only Core creates migrations.** Current version 4 → Core ships 5. UI must not add entities. | Core |
| `res/layout/**`, `res/drawable*/**`, `res/color/**`, `res/values/colors.xml`, `themes.xml`, `res/raw/**` | UI |
| `MainActivity`, `SetupGuideActivity`, `AppPickerActivity`, `AppGroupsActivity`, `UsageStatsActivity`, `ParentalControlActivity`, `ParentalAppPickerActivity`, `PinActivity`, all `*Adapter.kt`, `EdgeToEdge.kt`, `TransitionUtil.kt` | UI |
| `res/values/strings.xml` | Shared: Core adds keys prefixed `core_`; neither side edits the other's keys |
| `docs/agent-coordination/CORE_API_CONTRACT.md` | Core (UI read-only) |

### 10.1 Documented Core edits inside UI-owned files (ownership transfer, narrow scope)
Core will make only these logic edits in UI-owned files; each is a small, isolated hunk:

| File | Change | Why |
|---|---|---|
| `ParentalControlActivity.kt` | TIME-request approve/deny buttons call `SyncEngine.approveTimeRequest/denyTimeRequest` | Approve permanently inflated the daily allowance and flipped status before writing it |

Antigravity: the uncommitted `AppDiscovery.kt` work observed in the shared main checkout overlaps
Core's Phase D. Please do not commit it; switch the call sites to `InstalledAppRepository` instead.

## 11. Temporary compatibility adapters

* `ParentalControlState` public API is unchanged; `incrementConsumed(pkg)` is kept but Core no
  longer calls it (accounting is now interval-based via `addConsumedSeconds`).
* `SyncEngine.writeAppRestriction(...)` is kept and maps to `writeAppPolicy` with only a daily limit.
* `BlockerAccessibilityService.BLOCK_MODE_FOCUS_TIMER` / `BLOCK_MODE_PARENTAL_LIMIT` constants kept;
  `BLOCK_MODE_APP_RULE` added.

## 12. Behaviour-changing bug fixes shipped by Core (UI-visible)

1. GENTLE back press no longer bypasses the 15 s dismiss delay.
2. NUCLEAR block screen no longer shows the emergency pass.
3. Removing Device Admin (Strict Mode off, or via Settings) no longer ends a Focus session — it only re-enables uninstall. No UI change needed.
4. Parent "approve +10 min" is a same-day bonus, not a permanent allowance increase.
5. Changing the wall clock no longer ends a Focus session or resets a parental daily quota.

## 13. Usage examples

```kotlin
// Personal YouTube cycle: 10 min use / 2 min cooldown
lifecycleScope.launch {
    val result = AppRulesRepository.setPersonalRule(
        this@MyActivity, "com.google.android.youtube", "YouTube",
        AppRule.UsageCycle(usageAllowanceMs = 10 * 60_000L, cooldownMs = 2 * 60_000L))
    if (result is RuleWriteResult.Invalid) showErrors(result.errors)
}

// Render live counters
lifecycleScope.launch {
    repeatOnLifecycle(Lifecycle.State.STARTED) {
        AppRulesRepository.appStatuses.collect { rows -> adapter.submitList(rows) }
    }
}

// App selector
val apps = withContext(Dispatchers.IO) { InstalledAppRepository.getEligibleApps(context) }
```

## 13a. Firestore schema additions (parent → child, `families/{id}/config/current/apps/{pkg}`)

All optional and backward compatible; validated by `firestore.rules` (`validAppPolicy`).

| Field | Type | Meaning |
|---|---|---|
| `dailyLimitEnabled` | bool (default true) | false = no daily cap (other rules may still apply) |
| `blockNow` | bool | ImmediateBlock |
| `cycleUsageSeconds`, `cycleCooldownSeconds` | int 60..86400 or null (both or neither) | UsageCycle |
| `schedule` | list ≤ 14 of `{days:[1..7 ISO], startMinute, endMinute}` or null | Schedule |
| `bonusSeconds`, `bonusEpochDay` | int | same-day bonus from an approved TIME request |

TIME requests: `minutes` must be an int 1..240.

## 13b. Notes for UI

* Release test UI needs: per-app row showing `CycleProgress.remainingMs` / cooldown countdown from
  `appStatuses` (no local timers — the engine is the clock).
* The accessibility prominent-disclosure screen (Play policy, see compliance doc) is UI-owned and
  must stay a separate, dedicated consent step before sending the user to Accessibility settings.

## 14. Change log

| Version | Change |
|---|---|
| 1.0 | Initial contract. |
| 1.1 | `setPersonalRule`/`removePersonalRule` take `Context` first. `RuleType` is in `engine`. Loosening an active personal block also needs `force`. MainActivity edit dropped (fixed in AdminReceiver instead). Firestore field table (§13a). |
