package com.scrollguard.commitment

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import com.scrollguard.TimerState
import com.scrollguard.motivation.CommitmentMessage
import com.scrollguard.motivation.CommitmentMessageSelector
import com.scrollguard.motivation.MotivationRepository
import com.scrollguard.motivation.OnboardingPreferencesStore
import com.scrollguard.engine.android.EnforcementCoordinator
import com.scrollguard.rules.AppRulesRepository
import com.scrollguard.session.FocusSessionController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.random.Random

/**
 * Commitment verification. Owner decision DEC22 (supersedes "default OFF"): ON for a fresh install;
 * an explicit earlier choice (either key stored) is kept. While on, weakening any personal
 * commitment — ending a focus session, removing an app from it, disabling, deleting or loosening
 * a personal rule (blocking or not), deselecting it in Choose apps, or switching verification off
 * while personal limits exist — requires the five-stage challenge. Never used for parent-managed
 * restrictions (those need parent authorization) and never a security boundary.
 */
object CommitmentSettings {
    private const val PREFS = "mm_commitment"
    /** Legacy boolean (before modes). Still written so a downgrade keeps the user's choice. */
    private const val KEY_ENABLED = "verificationEnabled"
    private const val KEY_MODE = "verificationMode"

    /**
     * OFF (default): weakening a personal commitment only asks for a plain confirmation.
     * ARITHMETIC: the five-question challenge. ACCESSIBLE: the same five stages and messages, each
     * acknowledged after a short reading pause instead of answering arithmetic.
     */
    enum class Mode { OFF, ARITHMETIC, ACCESSIBLE }

    sealed class ChangeResult {
        object Changed : ChangeResult()
        /** Turning verification OFF now would bypass a commitment that is in force. */
        object RefusedCommitmentActive : ChangeResult()
    }

    private const val KEY_UPGRADE_CHECKED = "choiceUpgradeChecked_v1"

    /**
     * Pure: stored mode, falling back to the legacy flag (true meant the arithmetic challenge).
     * Nothing stored at all = no choice made yet = OFF. The owner's 1.0 brief (2027-01-02)
     * supersedes the DEC22 "verification on by default": the user must choose before the first
     * rule or Focus session ([CommitmentChoicePrompt]); nobody is enrolled silently.
     */
    @Suppress("UNUSED_PARAMETER")
    fun resolveMode(stored: String?, legacyEnabled: Boolean, legacyPresent: Boolean = true): Mode =
        stored?.let { s -> Mode.values().firstOrNull { it.name == s } }
            ?: if (legacyEnabled) Mode.ARITHMETIC else Mode.OFF

    /** Pure: an explicit choice exists when either key was ever written. */
    fun hasExplicitChoice(modeStored: Boolean, legacyStored: Boolean): Boolean = modeStored || legacyStored

    fun hasExplicitChoice(context: Context): Boolean = prefs(context).let {
        hasExplicitChoice(it.contains(KEY_MODE), it.contains(KEY_ENABLED))
    }

    /**
     * Pure: what the one-time upgrade check persists. An install that finished onboarding under
     * the old default has been protected by the arithmetic challenge all along, so it keeps that
     * exact behaviour, now recorded as an explicit choice. A fresh install gets nothing.
     */
    fun upgradeMode(alreadyChecked: Boolean, hasChoice: Boolean, onboardedBefore: Boolean): Mode? =
        if (!alreadyChecked && !hasChoice && onboardedBefore) Mode.ARITHMETIC else null

    /** Runs once per install, on the first start of this version. Cheap (one prefs file). */
    fun migrateImplicitDefault(context: Context, onboardedBefore: Boolean) {
        val p = prefs(context)
        val checked = p.getBoolean(KEY_UPGRADE_CHECKED, false)
        val edit = p.edit()
        upgradeMode(checked, hasExplicitChoice(context), onboardedBefore)?.let {
            edit.putString(KEY_MODE, it.name).putBoolean(KEY_ENABLED, true)
        }
        if (!checked) edit.putBoolean(KEY_UPGRADE_CHECKED, true).commit()
    }

    /** Pure: switching between ARITHMETIC and ACCESSIBLE is always allowed (both still verify);
     *  turning verification OFF directly is refused while a session runs or any personal rule
     *  exists — the caller then runs the challenge for CommitmentOperation.TurnOffVerification. */
    fun canChange(from: Mode, to: Mode, sessionRunning: Boolean, personalBlockActive: Boolean): Boolean =
        !(to == Mode.OFF && from != Mode.OFF && (sessionRunning || personalBlockActive))

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun mode(context: Context): Mode = prefs(context).let {
        resolveMode(it.getString(KEY_MODE, null), it.getBoolean(KEY_ENABLED, false), it.contains(KEY_ENABLED))
    }

    fun isEnabled(context: Context): Boolean = mode(context) != Mode.OFF

    /** Call off the main thread (reads Room). [verified] = a completed TurnOffVerification challenge. */
    fun setMode(context: Context, to: Mode, verified: Boolean = false): ChangeResult {
        val app = context.applicationContext
        val from = mode(app)
        if (to == Mode.OFF && from != Mode.OFF && !verified) {
            TimerState.load(app)
            AppRulesRepository.init(app)
            val personalRules = kotlinx.coroutines.runBlocking { AppRulesRepository.hasPersonalRules(app) }
            // A running Sleep night counts too: otherwise turning verification off would release it.
            val sleepNight = com.scrollguard.sleep.SleepModeController.changesNeedVerificationTonight()
            if (!canChange(from, to, TimerState.isRunning(), personalRules || sleepNight)) return ChangeResult.RefusedCommitmentActive
        }
        // commit(): the choice must survive an immediate kill (it decides whether rules are guarded).
        prefs(app).edit().putString(KEY_MODE, to.name).putBoolean(KEY_ENABLED, to != Mode.OFF).commit()
        return ChangeResult.Changed
    }

    /** Kept for existing callers: true = ARITHMETIC. */
    fun setEnabled(context: Context, enabled: Boolean): Boolean =
        setMode(context, if (enabled) Mode.ARITHMETIC else Mode.OFF) == ChangeResult.Changed
}

/**
 * Android side of the challenge: bundled library (loaded once, off the main thread), persisted
 * state (survives rotation, process death and reboot), local recent-message history, and
 * personalization from Codex's onboarding store ("minutemine_onboarding": profile, goals). Nothing leaves the device.
 */
object CommitmentRepository {
    private const val TAG = "Commitment"
    private const val PREFS = "mm_commitment_state"
    private const val KEY_STATE = "challenge"
    private const val KEY_RECENT = "recentIds"
    private const val RECENT_LIMIT = 300
    /** Local recent-question history (prompts), so consecutive challenges rarely repeat. */
    private const val KEY_RECENT_Q = "recentPrompts"
    private const val RECENT_Q_LIMIT = 40

    @Volatile private var byId: Map<String, CommitmentMessage> = emptyMap()

    /**
     * The single bundled library (assets/motivation/commitment_messages.jsonl), loaded once through
     * MotivationRepository. Call from a background thread (IO).
     */
    fun library(context: Context): List<CommitmentMessage> {
        val lib = MotivationRepository.commitmentLibrary(context.applicationContext)
        if (byId.size != lib.size) byId = lib.associateBy { it.id }
        return lib
    }

    fun message(context: Context, id: String?): CommitmentMessage? =
        if (id.isNullOrEmpty()) null else { if (byId.isEmpty()) library(context); byId[id] }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun recent(context: Context): List<String> =
        prefs(context).getString(KEY_RECENT, "").orEmpty().split(',').filter { it.isNotEmpty() }

    private fun bootCount(context: Context): Int =
        runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT) }.getOrDefault(-1)

    /**
     * Selection is delegated to the shared [CommitmentMessageSelector]: context relevance, Codex
     * onboarding profile/goal tags (OnboardingPreferencesStore), child-safe tone on paired child
     * devices and cross-session recent-history avoidance. The engine owns per-challenge diversity.
     */
    private fun picker(context: Context, random: Random): MessagePicker {
        val app = context.applicationContext
        val lib = library(app)
        val onboarding = OnboardingPreferencesStore.load(app)
        val recent = (recent(app) + MotivationRepository.recentCommitmentIds(app)).toSet()
        val childSafe = false // Personal Edition: no paired child devices
        val selector = CommitmentMessageSelector(java.util.Random(random.nextLong()))
        return { ctx, exclude, used ->
            selector.selectNext(lib, ctx, onboarding, exclude, used, recent, childSafe)
                ?.let { PickedMessage(it.id, it.categoryId) }
        }
    }

    /**
     * Ten questions (ChallengeSpec.SLEEP) for every Sleep-weakening operation, including turning
     * verification off while a Sleep schedule is on (that would remove Sleep's protection too).
     */
    fun specFor(context: Context, operation: CommitmentOperation): ChallengeSpec = when {
        operation.isSleepWeakening -> ChallengeSpec.SLEEP
        operation == CommitmentOperation.TurnOffVerification &&
            com.scrollguard.ui.sleep.SleepPreferencesStore.load(context).enabled -> ChallengeSpec.SLEEP
        else -> ChallengeSpec.STANDARD
    }

    /** Current challenge for [operation] (restored after recreation/process death/reboot) or a new one. */
    suspend fun startOrResume(context: Context, operation: CommitmentOperation): ChallengeState = withContext(Dispatchers.IO) {
        library(context) // render() reads messages on the main thread: never load them there
        // An approved change interrupted by a process death is finished first: starting a new
        // challenge must never overwrite (and so silently drop) its journal.
        executePendingIfAny(context)
        synchronized(this@CommitmentRepository) {
            val existing = load(context)
            // Same request still open (also on the final screen after process death): resume it.
            if (existing != null && existing.operation == operation && !existing.applied &&
                (existing.status == ChallengeStatus.IN_PROGRESS || existing.status == ChallengeStatus.COMPLETED)) {
                return@withContext existing
            }
            val random = Random(System.nanoTime())
            val s = CommitmentChallenge.start(UUID.randomUUID().toString(), operation, random, bootCount(context),
                picker(context, random), recentPrompts(context).toSet(), specFor(context, operation))
            save(context, s)
            s
        }
    }

    fun load(context: Context): ChallengeState? {
        val s = CommitmentChallenge.decode(prefs(context).getString(KEY_STATE, null)) ?: return null
        return CommitmentChallenge.restoreAfterBoot(s, bootCount(context), SystemClock.elapsedRealtime(), System.currentTimeMillis())
    }

    private const val PROMPT_SEP = '\u001E'

    private fun recentPrompts(context: Context): List<String> =
        prefs(context).getString(KEY_RECENT_Q, "").orEmpty().split(PROMPT_SEP).filter { it.isNotEmpty() }

    /** commit() (synchronous): a counted failure or completion must survive an immediate kill. */
    fun save(context: Context, s: ChallengeState): Boolean {
        val p = prefs(context)
        val recent = (recent(context) + s.shownIds).distinct().takeLast(RECENT_LIMIT)
        val prompts = (recentPrompts(context) + s.questions.map { it.expression }).distinct().takeLast(RECENT_Q_LIMIT)
        return p.edit().putString(KEY_STATE, CommitmentChallenge.encode(s)).putString(KEY_RECENT, recent.joinToString(","))
            .putString(KEY_RECENT_Q, prompts.joinToString(PROMPT_SEP.toString())).commit()
    }

    suspend fun submit(context: Context, s: ChallengeState, answer: Int?): Pair<ChallengeState, SubmitResult> = withContext(Dispatchers.IO) {
        synchronized(this@CommitmentRepository) {
            val random = Random(System.nanoTime())
            val r = CommitmentChallenge.submit(s, answer, SystemClock.elapsedRealtime(), System.currentTimeMillis(), random,
                { id -> message(context, id)?.categoryId }, picker(context, random))
            save(context, r.first)
            r
        }
    }

    /** Accessible path: see [CommitmentChallenge.acknowledge]. */
    suspend fun acknowledge(context: Context, s: ChallengeState): Pair<ChallengeState, SubmitResult> = withContext(Dispatchers.IO) {
        synchronized(this@CommitmentRepository) {
            val r = CommitmentChallenge.acknowledge(s, SystemClock.elapsedRealtime(), System.currentTimeMillis())
            save(context, r.first)
            r
        }
    }

    /** Cancels the stored challenge [id] (its current persisted state, never a stale copy). */
    fun cancel(context: Context, s: ChallengeState): ChallengeState = synchronized(this) {
        val current = load(context)?.takeIf { it.id == s.id } ?: return s
        CommitmentChallenge.cancel(current).also { save(context, it) }
    }

    /**
     * Confirm change: authorizes the completed challenge (persisted first) and applies its
     * operation exactly once. A second tap, a recreated screen or a late caller gets AlreadyExecuted.
     */
    suspend fun confirmAndExecute(context: Context): ExecResult = withContext(Dispatchers.IO) {
        synchronized(this@CommitmentRepository) {
            val s = load(context) ?: return@withContext ExecResult.NotCompleted
            if (s.status == ChallengeStatus.COMPLETED) save(context, CommitmentChallenge.authorize(s))
        }
        executeCompleted(context)
    }

    /** "Clear local data": drops the challenge state and the local recent-message history. */
    fun clearPersisted(context: Context) {
        check(prefs(context).edit().remove(KEY_STATE).remove(KEY_RECENT).remove(KEY_RECENT_Q).commit()) { "commitment" }
    }

    /** Whether the operation still needs verification right now (restriction may have expired). */
    fun stillRequired(context: Context, op: CommitmentOperation): Boolean {
        val app = context.applicationContext
        TimerState.load(app)
        return when (op) {
            CommitmentOperation.EndFocusSession -> TimerState.isRunning()
            is CommitmentOperation.RemoveFromFocusSession -> TimerState.isRunning() && op.packageName in TimerState.monitoredApps
            // Rule changes stay required while the stored rule would be weakened by them.
            is CommitmentOperation.DisablePersonalRule -> kotlinx.coroutines.runBlocking {
                AppRulesRepository.requiresVerification(app, op.packageName, null)
            }
            is CommitmentOperation.LoosenPersonalRule -> kotlinx.coroutines.runBlocking {
                op.rule == null || AppRulesRepository.requiresVerification(app, op.packageName, op.rule)
            }
            is CommitmentOperation.DeselectPersonalApps -> kotlinx.coroutines.runBlocking {
                op.packageNames.any { AppRulesRepository.requiresVerification(app, it, null) }
            }
            CommitmentOperation.TurnOffVerification -> CommitmentSettings.isEnabled(app)
            CommitmentOperation.ApplySleepChangeTonight ->
                com.scrollguard.sleep.SleepModeController.changesNeedVerificationTonight()
            is CommitmentOperation.ApplySleepSettings ->
                com.scrollguard.sleep.SleepSettingsGate.stillRequired(app, op)
        }
    }

    sealed class ExecResult {
        object Done : ExecResult()
        /** No longer produced: rule changes are carried by the operation and applied here. */
        @Deprecated("Rule operations execute in executeCompleted and return Done")
        object AuthorizedForCaller : ExecResult()
        object AlreadyExecuted : ExecResult()
        object NotCompleted : ExecResult()
        data class Failed(val message: String) : ExecResult()
    }

    /**
     * Executes ONLY the operation that started the completed challenge, exactly once. Re-validated
     * at execution time; parent rules are never touched (personal-source deletes only).
     */
    suspend fun executeCompleted(context: Context): ExecResult = withContext(Dispatchers.IO) {
        // One execution at a time (PinActivity result and MainActivity recovery can race).
        execMutex.withLock {
            val s = load(context) ?: return@withLock ExecResult.NotCompleted
            when (val step = CommitmentChallenge.beginExecution(s)) {
                CommitmentChallenge.ExecutionStep.NotAuthorized -> ExecResult.NotCompleted
                CommitmentChallenge.ExecutionStep.AlreadyApplied -> ExecResult.AlreadyExecuted
                is CommitmentChallenge.ExecutionStep.GiveUp -> {
                    save(context, step.journal)
                    Log.w(TAG, "Gave up after ${s.attempts} interrupted attempts: ${s.operation.encode().substringBefore(':')}")
                    ExecResult.Failed("The approved change could not be completed. Nothing more will be changed; please make the change again.")
                }
                is CommitmentChallenge.ExecutionStep.Run -> {
                    // Journal step 1 (claim) is durable BEFORE the change...
                    if (!save(context, step.journal)) return@withLock ExecResult.Failed("could not record the approved change")
                    if (step.recovering) Log.i(TAG, "Recovering interrupted ${step.operation.encode().substringBefore(':')} (attempt ${step.journal.attempts})")
                    val result = applyOperation(context, step.operation)
                    // ...and step 2 (finished) only AFTER it: a death in between re-runs it (idempotent).
                    save(context, CommitmentChallenge.finishExecution(step.journal))
                    Log.i(TAG, "Executed ${step.operation.encode().substringBefore(':')}: ${result.javaClass.simpleName}")
                    result
                }
            }
        }
    }

    private val execMutex = kotlinx.coroutines.sync.Mutex()

    /** Test hook: the stages of [executeCompleted] around the actual change. */
    @androidx.annotation.VisibleForTesting
    internal var applyOverride: (suspend (Context, CommitmentOperation) -> ExecResult)? = null

    /** Applies [op]. Every branch is idempotent: running it again after a crash is harmless. */
    private suspend fun applyOperation(context: Context, op: CommitmentOperation): ExecResult {
        applyOverride?.let { return it(context, op) }
        return when (op) {
            CommitmentOperation.EndFocusSession ->
                when (val r = FocusSessionController.end(context, FocusSessionController.Authorization.COMMITMENT_COMPLETED)) {
                    FocusSessionController.EndResult.Ended, FocusSessionController.EndResult.NotRunning -> ExecResult.Done
                    is FocusSessionController.EndResult.Failed -> ExecResult.Failed(r.message)
                    FocusSessionController.EndResult.NotAuthorized -> ExecResult.Failed("not authorized")
                }
            is CommitmentOperation.RemoveFromFocusSession ->
                when (val r = FocusSessionController.setMember(context, op.packageName, member = false, force = true)) {
                    FocusSessionController.MembershipResult.Saved -> ExecResult.Done
                    is FocusSessionController.MembershipResult.Failed -> ExecResult.Failed(r.message)
                    else -> ExecResult.Failed("unexpected $r")
                }
            // Personal-source writes only: parent rules and focus membership are never touched.
            is CommitmentOperation.DisablePersonalRule ->
                ruleResult(AppRulesRepository.applyVerifiedRemoval(context, listOf(op.packageName)))
            is CommitmentOperation.DeselectPersonalApps ->
                ruleResult(AppRulesRepository.applyVerifiedRemoval(context, op.packageNames))
            is CommitmentOperation.LoosenPersonalRule -> op.rule
                ?.let { ruleResult(AppRulesRepository.applyVerifiedLoosen(context, op.packageName, op.appName, it)) }
                ?: ExecResult.Failed("This request came from an older version. Please make the change again.")
            CommitmentOperation.TurnOffVerification ->
                when (CommitmentSettings.setMode(context, CommitmentSettings.Mode.OFF, verified = true)) {
                    CommitmentSettings.ChangeResult.Changed -> ExecResult.Done
                    CommitmentSettings.ChangeResult.RefusedCommitmentActive -> ExecResult.Failed("refused")
                }
            CommitmentOperation.ApplySleepChangeTonight -> {
                com.scrollguard.sleep.SleepModeController.applyVerifiedChange()
                ExecResult.Done
            }
            is CommitmentOperation.ApplySleepSettings ->
                when (com.scrollguard.sleep.SleepSettingsGate.applyVerified(context, op)) {
                    com.scrollguard.sleep.SleepSettingsGate.ApplyResult.Applied -> ExecResult.Done
                    com.scrollguard.sleep.SleepSettingsGate.ApplyResult.Stale ->
                        ExecResult.Failed("Your Sleep settings changed in the meantime. Nothing was applied; please make the change again.")
                    com.scrollguard.sleep.SleepSettingsGate.ApplyResult.Invalid -> ExecResult.Failed("invalid Sleep settings")
                    com.scrollguard.sleep.SleepSettingsGate.ApplyResult.Failed -> ExecResult.Failed("could not save Sleep settings")
                }
        }
    }

    private fun ruleResult(r: com.scrollguard.rules.RuleWriteResult): ExecResult = when (r) {
        com.scrollguard.rules.RuleWriteResult.Saved -> ExecResult.Done
        is com.scrollguard.rules.RuleWriteResult.Invalid -> ExecResult.Failed(r.errors.joinToString { it.name })
        is com.scrollguard.rules.RuleWriteResult.Failed -> ExecResult.Failed(r.message)
        com.scrollguard.rules.RuleWriteResult.RequiresVerification -> ExecResult.Failed("verification required")
    }

    /**
     * A challenge completed but the process died (or the screen was closed) before its result was
     * delivered: apply the authorized operation once. Every operation carries its own payload, so
     * the requested change is never lost and never applied twice (claim is exactly-once).
     */
    suspend fun executePendingIfAny(context: Context): ExecResult? {
        val s = withContext(Dispatchers.IO) { load(context) } ?: return null
        // Only a change the user confirmed; a challenge left on the final screen is not consent.
        if (s.status != ChallengeStatus.AUTHORIZED || s.applied) return null
        return executeCompleted(context)
    }
}

