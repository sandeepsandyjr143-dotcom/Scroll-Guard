package com.scrollguard

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
 * Host for the voluntary five-stage commitment challenge (DEC04 addendum). All state, question
 * generation, message selection, retry delays and persistence live in
 * [com.scrollguard.commitment] (the single authoritative engine); this screen only renders
 * [ChallengeState] and forwards input.
 *
 * Two equal verification paths, chosen in Settings ([CommitmentSettings.Mode]):
 *  - ARITHMETIC: one question per screen, answered on the keypad.
 *  - ACCESSIBLE: the same five stages and messages; each is acknowledged after a short reading
 *    pause (no arithmetic, no keypad).
 *
 * Contract: start with [intentFor]. RESULT_OK = the challenge completed; the caller then runs
 * CommitmentRepository.executeCompleted() (exactly-once). RESULT_CANCELED = Continue Focusing,
 * or the restriction ended on its own ([EXTRA_EXPIRED] = true). Never executes the operation
 * itself, never ends a session as a side effect, and never authorizes parent-managed changes or
 * device-owner release (see OwnerReleaseGate).
 */
class PinActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_OPERATION = "extra_commitment_operation"
        const val EXTRA_EXPIRED = "extra_commitment_expired"
        /** Brief pause after the last digit so a mistyped digit can still be deleted. */
        private const val ANSWER_CHECK_DELAY_MS = 350L

        fun intentFor(context: Context, op: CommitmentOperation): Intent =
            Intent(context, PinActivity::class.java).putExtra(EXTRA_OPERATION, op.encode())
    }

    private lateinit var binding: ActivityPinBinding
    private lateinit var operation: CommitmentOperation
    private var state: ChallengeState? = null
    private var entered = ""
    private var submitting = false
    private var accessible = false
    private val checkHandler = Handler(Looper.getMainLooper())
    private var pendingCheck: Runnable? = null
    private lateinit var digitButtons: List<android.widget.Button>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPinBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdge(binding.root)

        val op = intent.getStringExtra(EXTRA_OPERATION)?.let(CommitmentOperation::decode)
        if (op == null) { setResult(RESULT_CANCELED); finish(); return }
        operation = op
        accessible = CommitmentSettings.mode(this) == CommitmentSettings.Mode.ACCESSIBLE
        binding.tvHeader.setText(
            if (op is CommitmentOperation.EndFocusSession || op is CommitmentOperation.RemoveFromFocusSession)
                R.string.core_challenge_header else R.string.commitment_verify_rule_title
        )
        binding.btnCancel.contentDescription = getString(R.string.core_continue_focusing)

        digitButtons = listOf(binding.btn0, binding.btn1, binding.btn2, binding.btn3, binding.btn4,
            binding.btn5, binding.btn6, binding.btn7, binding.btn8, binding.btn9)
        digitButtons.forEachIndexed { digit, btn ->
            btn.setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onDigit(digit)
            }
        }
        binding.btnDel.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            pendingCheck?.let { checkHandler.removeCallbacks(it) }; pendingCheck = null
            if (entered.isNotEmpty()) { entered = entered.dropLast(1); renderInput() }
        }
        binding.btnAccessibleNext.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            acknowledge()
        }
        // Continue Focusing: available at every stage, including during a retry delay.
        binding.btnCancel.setOnClickListener { continueFocusing() }
        binding.btnContinueFocusing.setOnClickListener { continueFocusing() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = continueFocusing()
        })

        lifecycleScope.launch {
            if (!withContext(Dispatchers.IO) { CommitmentRepository.stillRequired(applicationContext, operation) }) {
                finishExpired(); return@launch
            }
            state = CommitmentRepository.startOrResume(applicationContext, operation)
            // Accessible path: arm the first stage's reading pause as soon as it is shown.
            if (accessible && state?.retryUntilElapsed == 0L && state?.status == ChallengeStatus.IN_PROGRESS) acknowledge()
            render()
            // Visible-only loop (stops with the screen): countdowns and natural-expiry detection.
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    renderRetry()
                    renderFocusRemaining()
                    val stillRequired = withContext(Dispatchers.IO) {
                        CommitmentRepository.stillRequired(applicationContext, operation)
                    }
                    if (!stillRequired && state?.status == ChallengeStatus.IN_PROGRESS) {
                        state?.let { s -> withContext(Dispatchers.IO) {
                            CommitmentRepository.save(applicationContext, CommitmentChallenge.expire(s))
                        } }
                        finishExpired(); return@repeatOnLifecycle
                    }
                    delay(1_000)
                }
            }
        }
    }

    private fun onDigit(d: Int) {
        val q = state?.current ?: return
        if (accessible || submitting || retrySeconds() > 0) return
        val len = q.answer.toString().length
        if (entered.length >= len) return
        entered += d
        renderInput()
        if (entered.length == len) {
            pendingCheck?.let { checkHandler.removeCallbacks(it) }
            val check = Runnable { submit(entered.toIntOrNull()) }
            pendingCheck = check
            checkHandler.postDelayed(check, ANSWER_CHECK_DELAY_MS)
        }
    }

    private fun submit(answer: Int?) {
        val s = state ?: return
        submitting = true
        lifecycleScope.launch {
            val (next, result) = CommitmentRepository.submit(applicationContext, s, answer)
            state = next
            entered = ""
            submitting = false
            if (handleResult(result)) return@launch
            render()
        }
    }

    private fun acknowledge() {
        val s = state ?: return
        if (submitting) return
        submitting = true
        lifecycleScope.launch {
            val (next, result) = CommitmentRepository.acknowledge(applicationContext, s)
            state = next
            submitting = false
            if (handleResult(result)) return@launch
            render()
        }
    }

    /** Returns true when the screen is finishing. */
    private fun handleResult(result: SubmitResult): Boolean {
        when (result) {
            SubmitResult.Completed -> {
                Toast.makeText(this, R.string.core_challenge_completed, Toast.LENGTH_SHORT).show()
                setResult(RESULT_OK)
                TransitionUtil.finishWithFade(this)
                return true
            }
            is SubmitResult.Incorrect ->
                Toast.makeText(this, R.string.core_challenge_incorrect, Toast.LENGTH_SHORT).show()
            else -> Unit
        }
        return false
    }

    private fun continueFocusing() {
        pendingCheck?.let { checkHandler.removeCallbacks(it) }
        val s = state
        lifecycleScope.launch {
            if (s != null) withContext(Dispatchers.IO) { CommitmentRepository.cancel(applicationContext, s) }
            setResult(RESULT_CANCELED)
            TransitionUtil.finishWithFade(this@PinActivity)
        }
    }

    private fun finishExpired() {
        Toast.makeText(this, R.string.core_challenge_expired, Toast.LENGTH_SHORT).show()
        setResult(RESULT_CANCELED, Intent().putExtra(EXTRA_EXPIRED, true))
        finish()
    }

    private fun retrySeconds(): Int = state?.let {
        CommitmentChallenge.retrySecondsRemaining(it, SystemClock.elapsedRealtime())
    } ?: 0

    private fun render() {
        val s = state ?: return
        val q = s.current ?: return
        val stage = s.index + 1
        binding.tvStepProgress.text = getString(R.string.commitment_step_format, stage, s.total)
        binding.progressSteps.max = s.total
        binding.progressSteps.progress = stage

        val msg = CommitmentRepository.message(this, s.currentMessageId)
        binding.tvMessageCategory.text = msg?.let { CommitmentCategory.displayNameFor(it.categoryId) }.orEmpty()
        binding.tvMessageHeadline.text = msg?.headline.orEmpty()
        binding.tvMessageSupporting.text = msg?.supportingMessage.orEmpty()
        val reflection = msg?.reflectionQuestion
        binding.tvReflectionQuestion.text = reflection.orEmpty()
        binding.tvReflectionQuestion.visibility = if (reflection.isNullOrBlank()) View.GONE else View.VISIBLE
        val messageVisibility = if (msg == null) View.GONE else View.VISIBLE
        binding.tvMessageCategory.visibility = messageVisibility
        binding.tvMessageHeadline.visibility = messageVisibility
        binding.tvMessageSupporting.visibility = messageVisibility

        val keypad = if (accessible) View.GONE else View.VISIBLE
        binding.tvTask.visibility = keypad
        binding.tvDots.visibility = keypad
        binding.gridKeypad.visibility = keypad
        binding.btnAccessibleNext.visibility = if (accessible) View.VISIBLE else View.GONE
        if (!accessible) binding.tvTask.text = getString(R.string.core_challenge_task, q.expression)
        renderInput()
        renderRetry()
        renderFocusRemaining()
    }

    private fun renderInput() {
        val len = state?.current?.answer?.toString()?.length ?: 0
        binding.tvDots.text = entered.padEnd(len, '○').chunked(1).joinToString(" ")
    }

    private fun renderRetry() {
        val s = state ?: return
        val secs = retrySeconds()
        val locked = secs > 0
        if (accessible) {
            binding.tvCooldown.visibility = View.GONE
            binding.btnAccessibleNext.isEnabled = !locked && !submitting
            binding.btnAccessibleNext.text = if (locked) getString(R.string.commitment_accessible_wait, secs)
                else getString(R.string.commitment_accessible_next, s.index + 1, s.total)
            return
        }
        digitButtons.forEach { it.isEnabled = !locked }
        binding.btnDel.isEnabled = !locked
        binding.tvCooldown.visibility = if (locked) View.VISIBLE else View.GONE
        if (locked) binding.tvCooldown.text = getString(R.string.core_challenge_retry_in, secs)
    }

    private fun renderFocusRemaining() {
        val remaining = if (TimerState.isRunning()) TimerState.getRemainingSeconds() else 0L
        val show = remaining > 0 && (operation is CommitmentOperation.EndFocusSession ||
            operation is CommitmentOperation.RemoveFromFocusSession)
        binding.tvFocusRemaining.visibility = if (show) View.VISIBLE else View.GONE
        if (show) binding.tvFocusRemaining.text =
            getString(R.string.commitment_remaining_focus_format, TimerState.fmtTime(remaining))
    }

    override fun onDestroy() {
        pendingCheck?.let { checkHandler.removeCallbacks(it) }
        super.onDestroy()
    }
}
