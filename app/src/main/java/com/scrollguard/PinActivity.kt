package com.scrollguard

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.scrollguard.commitment.ChallengeState
import com.scrollguard.commitment.ChallengeStatus
import com.scrollguard.commitment.CommitmentChallenge
import com.scrollguard.commitment.CommitmentOperation
import com.scrollguard.commitment.CommitmentRepository
import com.scrollguard.commitment.CommitmentSettings
import com.scrollguard.commitment.SubmitResult
import com.scrollguard.databinding.ActivityPinBinding
import com.scrollguard.motivation.CommitmentCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Host for the voluntary five-stage commitment challenge. The engine ([CommitmentChallenge])
 * owns the questions: 3 arithmetic (1 add, 1 sub, 1 mul) + 2 general knowledge, all multiple
 * choice with an explicit Submit, persisted with the challenge so rotation and process death
 * resume the same stage. Each stage shows its own offline message; completion leads to the final
 * trust confirmation. Never parental authentication: parent rules are not reachable from here.
 */
class PinActivity : AppCompatActivity() {

    companion object {
        private const val DEADLINE_PREFS = "mm_question_deadline"
        const val QUESTION_DEADLINE_MS = 60_000L
        const val EXTRA_OPERATION = "extra_commitment_operation"
        const val EXTRA_EXPIRED = "extra_commitment_expired"
        /** RESULT_OK only: the authorized change was applied here (true) or failed (false + error). */
        const val EXTRA_APPLIED = "extra_commitment_applied"
        const val EXTRA_ERROR = "extra_commitment_error"
        private const val STATE_SELECTED = "selected_choice"

        fun intentFor(context: Context, op: CommitmentOperation): Intent =
            Intent(context, PinActivity::class.java).putExtra(EXTRA_OPERATION, op.encode())
    }

    private lateinit var binding: ActivityPinBinding
    private lateinit var operation: CommitmentOperation
    private var state: ChallengeState? = null
    private var submitting = false
    private var accessible = false
    /** Choice index selected for the current stage; -1 when none (Submit disabled). */
    private var selected = -1
    private lateinit var choiceButtons: List<com.google.android.material.button.MaterialButton>

    override fun onCreate(savedInstanceState: Bundle?) {
        // Owner decision DEC22: the commitment challenge (every question, retry and the final
        // screen) is never captured — screenshots, screen recording/sharing and the Recents
        // preview show a blank window. Set before super/setContentView so no frame, including a
        // recreated one, is ever drawn unprotected. This window only: other screens are unaffected,
        // and TalkBack is not affected by FLAG_SECURE.
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        super.onCreate(savedInstanceState)
        binding = ActivityPinBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdge(binding.root)

        val op = intent.getStringExtra(EXTRA_OPERATION)?.let(CommitmentOperation::decode)
        if (op == null) { setResult(RESULT_CANCELED); finish(); return }
        operation = op
        accessible = CommitmentSettings.mode(this) == CommitmentSettings.Mode.ACCESSIBLE
        binding.tvHeader.setText(
            when {
                op.isSleepWeakening -> R.string.commitment_confirm_decision_title
                op is CommitmentOperation.EndFocusSession || op is CommitmentOperation.RemoveFromFocusSession ->
                    R.string.core_challenge_header
                else -> R.string.commitment_verify_rule_title
            }
        )
        if (op.isSleepWeakening) {
            binding.btnContinueFocusing.setText(R.string.sleep_return_to_sleep_mode)
            binding.btnKeepMyLimit.setText(R.string.sleep_continue_sleeping)
            binding.root.setBackgroundColor(androidx.core.content.ContextCompat.getColor(this, R.color.sleep_bg))
            binding.tvHeader.setTextColor(androidx.core.content.ContextCompat.getColor(this, R.color.sleep_text_primary))
            binding.tvFinalTrustTitle.setTextColor(androidx.core.content.ContextCompat.getColor(this, R.color.sleep_text_primary))
            binding.tvFinalTrustBody.setTextColor(androidx.core.content.ContextCompat.getColor(this, R.color.sleep_text_secondary))
        }
        selected = savedInstanceState?.getInt(STATE_SELECTED, -1) ?: -1

        choiceButtons = listOf(binding.btnChoice0, binding.btnChoice1, binding.btnChoice2, binding.btnChoice3)
        binding.groupChoices.addOnButtonCheckedListener { group, checkedId, isChecked ->
            val idx = choiceButtons.indexOfFirst { it.id == checkedId }
            if (isChecked) {
                group.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                selected = idx
            } else if (selected == idx) {
                selected = -1
            }
            renderSubmitEnabled()
        }
        binding.btnSubmitChoice.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            if (selected >= 0) submit(selected)
        }
        binding.btnAccessibleNext.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            acknowledge()
        }
        binding.btnContinueFocusing.setOnClickListener { continueFocusing() }
        binding.btnKeepMyLimit.setOnClickListener { continueFocusing() }
        binding.btnConfirmChange.setOnClickListener { confirmChange() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = continueFocusing()
        })

        lifecycleScope.launch {
            if (!withContext(Dispatchers.IO) { CommitmentRepository.stillRequired(applicationContext, operation) }) {
                finishExpired(); return@launch
            }
            val loaded = CommitmentRepository.startOrResume(applicationContext, operation)
            state = loaded
            if (accessible && loaded.retryUntilElapsed == 0L && loaded.status == ChallengeStatus.IN_PROGRESS) acknowledge()
            render()
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    delay(1000L)
                    if (!withContext(Dispatchers.IO) { CommitmentRepository.stillRequired(applicationContext, operation) }) {
                        finishExpired(); break
                    }
                    renderLockAndTimer()
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_SELECTED, selected)
    }

    private fun acknowledge() {
        val s = state ?: return
        if (submitting) return
        submitting = true
        lifecycleScope.launch {
            val (next, result) = CommitmentRepository.acknowledge(applicationContext, s)
            state = next; submitting = false
            handleResult(result)
        }
    }

    private fun submit(choiceIndex: Int) {
        val s = state ?: return
        if (submitting) return
        if (CommitmentChallenge.retrySecondsRemaining(s, SystemClock.elapsedRealtime()) > 0) { renderLockAndTimer(); return }
        submitting = true
        renderSubmitEnabled()
        lifecycleScope.launch {
            val (next, result) = CommitmentRepository.submit(applicationContext, s, choiceIndex)
            state = next
            submitting = false
            if (result !is SubmitResult.RetryLocked) clearSelection()
            handleResult(result)
        }
    }

    /**
     * Master brief §19: each arithmetic-mode question has a visible 60-second deadline, starting
     * once it is answerable (after any retry pause). Monotonic and persisted per question
     * (challenge id + stage + failure count), so rotation or process recreation never restarts it.
     * Expiry is an unsuccessful attempt through the normal submit path: the restriction stays, a
     * fresh question and the progressive retry delay follow. Not used on the accessible path.
     */
    private fun renderQuestionDeadline(s: com.scrollguard.commitment.ChallengeState, locked: Boolean) {
        val active = !accessible && !locked && !submitting && s.status == ChallengeStatus.IN_PROGRESS &&
            binding.layoutChallengeActive.visibility == View.VISIBLE
        if (!active) { binding.tvQuestionTimer.visibility = View.GONE; return }
        val prefs = getSharedPreferences(DEADLINE_PREFS, MODE_PRIVATE)
        val key = "${s.id}:${s.index}:${s.failures}"
        val now = SystemClock.elapsedRealtime()
        var deadline = prefs.getLong(key, 0L)
        if (deadline == 0L || deadline - now > QUESTION_DEADLINE_MS) { // new question, or a reboot reset the clock
            deadline = now + QUESTION_DEADLINE_MS
            prefs.edit().clear().putLong(key, deadline).apply()
        }
        val left = ((deadline - now + 999) / 1000).toInt()
        if (left <= 0) {
            binding.tvQuestionTimer.visibility = View.GONE
            Toast.makeText(this, R.string.core_question_time_up, Toast.LENGTH_SHORT).show()
            submit(-1) // no choice = unsuccessful attempt
            return
        }
        binding.tvQuestionTimer.visibility = View.VISIBLE
        binding.tvQuestionTimer.text = getString(R.string.core_question_timer_format, left / 60, left % 60)
    }

    private fun clearSelection() {
        selected = -1
        binding.groupChoices.clearChecked()
    }

    private fun handleResult(result: SubmitResult) {
        when (result) {
            is SubmitResult.Completed -> showFinalTrustScreen()
            is SubmitResult.Correct -> {
                if (accessible) acknowledge()
                render()
            }
            is SubmitResult.Incorrect -> {
                Toast.makeText(this, R.string.pin_failure, Toast.LENGTH_SHORT).show()
                render()
            }
            is SubmitResult.RetryLocked -> renderLockAndTimer()
            is SubmitResult.NotActive -> finishExpired()
        }
    }

    private fun showFinalTrustScreen() {
        binding.layoutChallengeActive.visibility = View.GONE
        binding.layoutFinalTrust.visibility = View.VISIBLE
    }

    /**
     * Confirm change: the change is authorized, persisted and applied here, exactly once, before
     * the screen closes. Callers only refresh; a lost or duplicate result callback changes nothing.
     */
    private var confirming = false
    private fun confirmChange() {
        if (confirming) return
        confirming = true
        binding.btnConfirmChange.isEnabled = false
        binding.btnKeepMyLimit.isEnabled = false
        lifecycleScope.launch {
            val r = CommitmentRepository.confirmAndExecute(applicationContext)
            val data = Intent()
            when (r) {
                CommitmentRepository.ExecResult.Done, CommitmentRepository.ExecResult.AlreadyExecuted ->
                    data.putExtra(EXTRA_APPLIED, true)
                is CommitmentRepository.ExecResult.Failed ->
                    data.putExtra(EXTRA_APPLIED, false).putExtra(EXTRA_ERROR, r.message)
                else -> data.putExtra(EXTRA_APPLIED, false)
            }
            setResult(RESULT_OK, data)
            TransitionUtil.finishWithFade(this@PinActivity)
        }
    }

    /** Continue Focusing / Keep my limit / Back: the original rule and timer stay untouched. */
    private fun continueFocusing() {
        if (confirming) return
        // Synchronous: the cancellation is persisted before the screen goes away, so neither a
        // process death nor executePendingIfAny can apply the declined change afterwards.
        state?.let { CommitmentRepository.cancel(applicationContext, it) }
        setResult(RESULT_CANCELED)
        TransitionUtil.finishWithFade(this)
    }

    private fun finishExpired() {
        Toast.makeText(this, R.string.core_challenge_expired, Toast.LENGTH_SHORT).show()
        setResult(RESULT_CANCELED, Intent().putExtra(EXTRA_EXPIRED, true))
        TransitionUtil.finishWithFade(this)
    }

    private fun render() {
        val s = state ?: return
        if (s.status == ChallengeStatus.COMPLETED) {
            showFinalTrustScreen(); return
        }
        binding.layoutChallengeActive.visibility = View.VISIBLE
        binding.layoutFinalTrust.visibility = View.GONE

        binding.tvStepProgress.text = getString(R.string.commitment_step_format, s.index + 1, s.total)
        binding.progressSteps.max = s.total
        binding.progressSteps.progress = s.index + 1

        val msg = CommitmentRepository.message(applicationContext, s.currentMessageId)
        if (msg != null) {
            binding.tvMessageCategory.text = CommitmentCategory.displayNameFor(msg.categoryId)
            binding.tvMessageHeadline.text = msg.headline
            binding.tvMessageSupporting.text = msg.supportingMessage
            binding.tvReflectionQuestion.text = msg.reflectionQuestion.orEmpty()
            binding.tvReflectionQuestion.visibility = if (msg.reflectionQuestion.isNullOrBlank()) View.GONE else View.VISIBLE
        }

        val q = s.current
        if (accessible || q == null) {
            binding.tvTask.visibility = View.GONE
            binding.groupChoices.visibility = View.GONE
            binding.btnSubmitChoice.visibility = View.GONE
            binding.btnAccessibleNext.visibility = View.VISIBLE
        } else {
            binding.tvTask.visibility = View.VISIBLE
            binding.tvTask.text = q.expression
            binding.groupChoices.visibility = View.VISIBLE
            binding.btnSubmitChoice.visibility = View.VISIBLE
            binding.btnAccessibleNext.visibility = View.GONE
            choiceButtons.forEachIndexed { idx, btn ->
                val label = q.choices.getOrNull(idx)
                btn.visibility = if (label == null) View.GONE else View.VISIBLE
                btn.text = label.orEmpty()
                btn.contentDescription = label?.let { getString(R.string.commitment_choice_cd, idx + 1, q.choices.size, it) }
            }
            if (selected >= 0 && selected < q.choices.size) binding.groupChoices.check(choiceButtons[selected].id)
            else clearSelection()
        }
        renderLockAndTimer()
    }

    private fun renderSubmitEnabled() {
        val s = state
        val locked = s != null && CommitmentChallenge.retrySecondsRemaining(s, SystemClock.elapsedRealtime()) > 0
        binding.btnSubmitChoice.isEnabled = selected >= 0 && !submitting && !locked
    }

    private fun renderLockAndTimer() {
        val remFocus = if (operation is CommitmentOperation.EndFocusSession || operation is CommitmentOperation.RemoveFromFocusSession) {
            TimerState.load(applicationContext)
            if (TimerState.isRunning()) TimerState.getRemainingSeconds() else null
        } else null
        if (remFocus != null && remFocus > 0L) {
            binding.tvFocusRemaining.visibility = View.VISIBLE
            binding.tvFocusRemaining.text = getString(R.string.commitment_remaining_focus_format, TimerState.fmtTime(remFocus))
        } else {
            binding.tvFocusRemaining.visibility = View.GONE
        }

        val s = state ?: return
        val lockSec = CommitmentChallenge.retrySecondsRemaining(s, SystemClock.elapsedRealtime())
        val locked = lockSec > 0
        binding.tvCooldown.visibility = if (locked) View.VISIBLE else View.GONE
        if (locked) {
            binding.tvCooldown.text = getString(R.string.commitment_retry_cooldown_format, lockSec)
        }
        renderQuestionDeadline(s, locked)
        choiceButtons.forEach { it.isEnabled = !locked }
        binding.btnAccessibleNext.isEnabled = !locked
        renderSubmitEnabled()
    }
}
