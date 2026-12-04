package com.scrollguard.commitment

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import com.scrollguard.TimerState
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
    private const val KEY_ENABLED = "verificationEnabled"

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    /** Turning it ON is always allowed. Turning it OFF while a session is running would bypass
     *  the commitment, so it only takes effect when no session is active. */
    fun setEnabled(context: Context, enabled: Boolean): Boolean {
        val app = context.applicationContext
        if (!enabled && isEnabled(app)) {
            TimerState.load(app)
            if (TimerState.isRunning()) return false
        }
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()
        return true
    }
}

/**
 * Android side of the challenge: bundled library (loaded once, off the main thread), persisted
 * state (survives rotation, process death and reboot), local recent-message history, and
 * profile tags read from Codex's local onboarding store. Nothing leaves the device.
 */
object CommitmentRepository {
    private const val TAG = "Commitment"
    private const val PREFS = "mm_commitment_state"
    private const val KEY_STATE = "challenge"
    private const val KEY_RECENT = "recentIds"
    private const val RECENT_LIMIT = 300
    private const val ASSET_DIR = "commitment"

    /** Codex onboarding contract: StringSet of [Profiles] tags in prefs "mm_onboarding". */
    const val ONBOARDING_PREFS = "mm_onboarding"
    const val ONBOARDING_PROFILE_TAGS = "profile_tags"

    @Volatile private var selector: CommitmentMessageSelector? = null
    @Volatile private var library: List<CommitmentMessage> = emptyList()

    /** Loads every category file once. Call from a background thread (IO). */
    fun library(context: Context): List<CommitmentMessage> {
        selector?.let { return library }
        synchronized(this) {
            selector?.let { return library }
            val am = context.applicationContext.assets
            val all = ArrayList<CommitmentMessage>()
            val files = runCatching { am.list(ASSET_DIR)?.filter { it.endsWith(".tsv") }?.sorted() }.getOrNull().orEmpty()
            for (f in files) {
                runCatching {
                    am.open("$ASSET_DIR/$f").bufferedReader(Charsets.UTF_8).use { r ->
                        val res = CommitmentMessageParser.parse(r.readText(), f)
                        if (res.errors.isNotEmpty()) Log.w(TAG, "$f: ${res.errors.size} malformed lines skipped")
                        all += res.messages
                    }
                }.onFailure { Log.w(TAG, "Cannot read $f", it) }
            }
            library = all
            selector = CommitmentMessageSelector(all)
            return all
        }
    }

    fun message(context: Context, id: String?): CommitmentMessage? =
        if (id.isNullOrEmpty()) null else { library(context); selector?.byId(id) }

    fun profiles(context: Context): Set<String> =
        context.applicationContext.getSharedPreferences(ONBOARDING_PREFS, Context.MODE_PRIVATE)
            .getStringSet(ONBOARDING_PROFILE_TAGS, emptySet()).orEmpty().filter { it in Profiles.ALL }.toSet()

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun recent(context: Context): List<String> =
        prefs(context).getString(KEY_RECENT, "").orEmpty().split(',').filter { it.isNotEmpty() }

    private fun bootCount(context: Context): Int =
        runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT) }.getOrDefault(-1)

    private fun picker(context: Context, random: Random): MessagePicker {
        library(context)
        val sel = selector!!
        val profiles = profiles(context)
        val recent = recent(context)
        return { ctx, exclude, used -> sel.pick(random, ctx, profiles, exclude, recent, used) }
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
                { id -> selector?.byId(id)?.category }, picker(context, random))
            save(context, r.first)
            r
        }
    }

    fun cancel(context: Context, s: ChallengeState): ChallengeState = CommitmentChallenge.cancel(s).also { save(context, it) }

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

