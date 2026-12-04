package com.scrollguard.session

import android.content.Context
import android.content.Intent
import android.util.Log
import com.scrollguard.TimerService
import com.scrollguard.TimerState
import com.scrollguard.commitment.CommitmentSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Core contract for the personal Focus Session (DEC04 §10, §11). UI (Antigravity) presents;
 * this object decides and persists. It never touches per-app rules or parent policy: ending a
 * session only resets TimerState, so individual rules and parent-managed restrictions survive.
 *
 * End Session flow:
 *   when (FocusSessionController.requestEnd(ctx)) {
 *     NotRunning           -> nothing to do
 *     ConfirmOnly          -> show "End session / Continue focusing"; on End: end(ctx, CONFIRMED)
 *     RequiresCommitment   -> start the commitment challenge (CommitmentOperation.EndFocusSession);
 *                             on completion: end(ctx, COMMITMENT_COMPLETED)
 *   }
 * Continue Focusing is deliberately a no-op: dismiss the UI; the session and timer are untouched.
 * No arithmetic is required unless the user voluntarily enabled commitment verification.
 */
object FocusSessionController {
    private const val TAG = "FocusSession"

    data class Snapshot(
        val active: Boolean,
        val phase: TimerState.Phase,
        /** Seconds left in the current phase (ALLOWED: usable budget left). */
        val remainingSeconds: Long,
        val strictness: TimerState.Strictness,
        /** Apps selected for the global focus session (NOT individual rules). */
        val members: Set<String>,
        /** User opted into commitment verification for weakening an active session. */
        val commitmentVerification: Boolean
    )

    sealed class EndRequest {
        object NotRunning : EndRequest()
        data class ConfirmOnly(val remainingSeconds: Long) : EndRequest()
        data class RequiresCommitment(val remainingSeconds: Long) : EndRequest()
    }

    enum class Authorization { CONFIRMED, COMMITMENT_COMPLETED }

    sealed class EndResult {
        object Ended : EndResult()
        object NotRunning : EndResult()
        /** Commitment verification is on and was not completed. */
        object NotAuthorized : EndResult()
        data class Failed(val message: String) : EndResult()
    }

    sealed class MembershipResult {
        object Saved : MembershipResult()
        /** Removing an app from a running session weakens it: confirm (or complete the challenge). */
        object RequiresConfirmation : MembershipResult()
        object RequiresCommitment : MembershipResult()
        data class Failed(val message: String) : MembershipResult()
    }

    private val _members = MutableStateFlow<Set<String>>(emptySet())
    /** Observable focus-session membership, for the unified app picker and Apps dashboard. */
    val members: StateFlow<Set<String>> = _members.asStateFlow()

    fun refresh(context: Context) {
        TimerState.load(context.applicationContext)
        _members.value = HashSet(TimerState.monitoredApps)
    }

    fun snapshot(context: Context): Snapshot {
        refresh(context)
        return Snapshot(
            active = TimerState.isRunning(),
            phase = TimerState.phase,
            remainingSeconds = TimerState.getRemainingSeconds(),
            strictness = TimerState.strictness,
            members = _members.value,
            commitmentVerification = CommitmentSettings.isEnabled(context)
        )
    }

    fun requestEnd(context: Context): EndRequest {
        val s = snapshot(context)
        return when {
            !s.active -> EndRequest.NotRunning
            s.commitmentVerification -> EndRequest.RequiresCommitment(s.remainingSeconds)
            else -> EndRequest.ConfirmOnly(s.remainingSeconds)
        }
    }

    /** Ends the personal session now. Idempotent: a second call returns NotRunning. */
    fun end(context: Context, authorization: Authorization): EndResult {
        val app = context.applicationContext
        TimerState.load(app)
        if (!TimerState.isRunning()) return EndResult.NotRunning
        if (CommitmentSettings.isEnabled(app) && authorization != Authorization.COMMITMENT_COMPLETED) {
            return EndResult.NotAuthorized
        }
        return try {
            TimerState.reset(app)
            // Stops the foreground notification; TimerService's own reset is a no-op on IDLE.
            runCatching { app.startService(Intent(app, TimerService::class.java).apply { action = "RESET" }) }
                .onFailure { Log.w(TAG, "TimerService stop deferred (background start refused)", it) }
            TimerState.publishTick()
            _members.value = HashSet(TimerState.monitoredApps)
            if (TimerState.isRunning()) EndResult.Failed("session still running after reset") else EndResult.Ended
        } catch (e: Exception) {
            Log.e(TAG, "End session failed", e)
            EndResult.Failed(e.message ?: "end failed")
        }
    }

    /**
     * Adds/removes [packageName] from the focus session app list. Adding is always allowed.
     * Removing while a session is running needs [force] (granted after confirmation or the
     * commitment challenge); previously the picker removed it instantly, silently unblocking a
     * LOCKED app.
     */
    fun setMember(context: Context, packageName: String, member: Boolean, force: Boolean = false): MembershipResult {
        val app = context.applicationContext
        return try {
            TimerState.load(app)
            if (!member && packageName in TimerState.monitoredApps && TimerState.isRunning() && !force) {
                return if (CommitmentSettings.isEnabled(app)) MembershipResult.RequiresCommitment
                else MembershipResult.RequiresConfirmation
            }
            if (member) TimerState.monitoredApps.add(packageName) else TimerState.monitoredApps.remove(packageName)
            TimerState.save(app)
            _members.value = HashSet(TimerState.monitoredApps)
            TimerState.publishTick()
            MembershipResult.Saved
        } catch (e: Exception) {
            Log.e(TAG, "setMember failed", e)
            MembershipResult.Failed(e.message ?: "save failed")
        }
    }
}
