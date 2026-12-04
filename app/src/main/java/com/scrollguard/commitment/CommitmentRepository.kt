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
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.random.Random

/**
 * Voluntary commitment verification (default OFF). When the user turns it on, weakening an active
 * personal commitment (ending a focus session, removing an app from it, disabling/loosening a
 * personal rule that is blocking) requires the five-stage challenge. Never used for parent-managed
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

    /** Pure: stored mode, falling back to the legacy flag (true meant the arithmetic challenge). */
    fun resolveMode(stored: String?, legacyEnabled: Boolean): Mode =
        stored?.let { s -> Mode.values().firstOrNull { it.name == s } }
            ?: if (legacyEnabled) Mode.ARITHMETIC else Mode.OFF

    /** Pure: switching between ARITHMETIC and ACCESSIBLE is always allowed (both still verify);
     *  turning verification OFF is refused while a session or a personal block is in force. */
    fun canChange(from: Mode, to: Mode, sessionRunning: Boolean, personalBlockActive: Boolean): Boolean =
        !(to == Mode.OFF && from != Mode.OFF && (sessionRunning || personalBlockActive))

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun mode(context: Context): Mode = prefs(context).let { resolveMode(it.getString(KEY_MODE, null), it.getBoolean(KEY_ENABLED, false)) }

    fun isEnabled(context: Context): Boolean = mode(context) != Mode.OFF

    fun setMode(context: Context, to: Mode): ChangeResult {
        val app = context.applicationContext
        val from = mode(app)
        if (to == Mode.OFF && from != Mode.OFF) {
            TimerState.load(app)
            AppRulesRepository.init(app)
            val personalBlock = EnforcementCoordinator.statuses.value.any {
                com.scrollguard.engine.PolicyResolver.Source.PERSONAL_RULE in EnforcementCoordinator.restrictionSources(it.packageName)
            }
            if (!canChange(from, to, TimerState.isRunning(), personalBlock)) return ChangeResult.RefusedCommitmentActive
        }
        prefs(app).edit().putString(KEY_MODE, to.name).putBoolean(KEY_ENABLED, to != Mode.OFF).apply()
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
        val childSafe = com.scrollguard.protection.OwnerReleaseGate.isPairedChild(app)
        val selector = CommitmentMessageSelector(java.util.Random(random.nextLong()))
        return { ctx, exclude, used ->
            selector.selectNext(lib, ctx, onboarding, exclude, used, recent, childSafe)
                ?.let { PickedMessage(it.id, it.categoryId) }
        }
    }

    /** Current challenge for [operation] (restored after recreation/process death/reboot) or a new one. */
    suspend fun startOrResume(context: Context, operation: CommitmentOperation): ChallengeState = withContext(Dispatchers.IO) {
        library(context) // render() reads messages on the main thread: never load them there
        synchronized(this@CommitmentRepository) {
            val existing = load(context)
            if (existing != null && existing.operation == operation && existing.status == ChallengeStatus.IN_PROGRESS) {
                return@withContext existing
            }
            val random = Random(System.nanoTime())
            val s = CommitmentChallenge.start(UUID.randomUUID().toString(), operation, random, bootCount(context), picker(context, random))
            save(context, s)
            s
        }
    }

    fun load(context: Context): ChallengeState? {
        val s = CommitmentChallenge.decode(prefs(context).getString(KEY_STATE, null)) ?: return null
        return CommitmentChallenge.restoreAfterBoot(s, bootCount(context), SystemClock.elapsedRealtime(), System.currentTimeMillis())
    }

    /** commit() (synchronous): a counted failure or completion must survive an immediate kill. */
    fun save(context: Context, s: ChallengeState) {
        val p = prefs(context)
        val recent = (recent(context) + s.shownIds).distinct().takeLast(RECENT_LIMIT)
        p.edit().putString(KEY_STATE, CommitmentChallenge.encode(s)).putString(KEY_RECENT, recent.joinToString(",")).commit()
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

    fun cancel(context: Context, s: ChallengeState): ChallengeState = CommitmentChallenge.cancel(s).also { save(context, it) }

    /** "Clear local data": drops the challenge state and the local recent-message history. */
    fun clearPersisted(context: Context) {
        prefs(context).edit().remove(KEY_STATE).remove(KEY_RECENT).commit()
    }

    /** Whether the operation still needs verification right now (restriction may have expired). */
    fun stillRequired(context: Context, op: CommitmentOperation): Boolean {
        val app = context.applicationContext
        TimerState.load(app)
        return when (op) {
            CommitmentOperation.EndFocusSession -> TimerState.isRunning()
            is CommitmentOperation.RemoveFromFocusSession -> TimerState.isRunning() && op.packageName in TimerState.monitoredApps
            is CommitmentOperation.DisablePersonalRule, is CommitmentOperation.LoosenPersonalRule -> {
                val pkg = (op as? CommitmentOperation.DisablePersonalRule)?.packageName
                    ?: (op as CommitmentOperation.LoosenPersonalRule).packageName
                AppRulesRepository.init(app)
                EnforcementCoordinator.restrictionSources(pkg).contains(com.scrollguard.engine.PolicyResolver.Source.PERSONAL_RULE)
            }
        }
    }

    sealed class ExecResult {
        object Done : ExecResult()
        /** Rule operations: the caller holds the edited rule; it may now save it with force = true. */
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
        val (claimed, op) = synchronized(this@CommitmentRepository) {
            val s = load(context) ?: return@withContext ExecResult.NotCompleted
            if (s.status != ChallengeStatus.COMPLETED) return@withContext ExecResult.NotCompleted
            if (s.executed) return@withContext ExecResult.AlreadyExecuted
            CommitmentChallenge.claim(s).also { save(context, it.first) }
        }
        when (op) {
            null -> ExecResult.AlreadyExecuted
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
            is CommitmentOperation.DisablePersonalRule, is CommitmentOperation.LoosenPersonalRule ->
                ExecResult.AuthorizedForCaller
        }.also { if (claimed.executed) Log.i(TAG, "Executed ${op?.encode()}") }
    }

    /**
     * A challenge completed but the process died before its caller executed it: run the
     * payload-free operations (end session / remove app) once, if still applicable. Rule edits
     * are not replayed — the edited values lived only in the closed editor.
     */
    suspend fun executePendingIfAny(context: Context): ExecResult? {
        val s = withContext(Dispatchers.IO) { load(context) } ?: return null
        if (s.status != ChallengeStatus.COMPLETED || s.executed) return null
        if (s.operation !is CommitmentOperation.EndFocusSession && s.operation !is CommitmentOperation.RemoveFromFocusSession) return null
        return executeCompleted(context)
    }
}

