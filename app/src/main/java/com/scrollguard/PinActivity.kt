package com.scrollguard

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Button
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.scrollguard.commitment.AnswerValidationResult
import com.scrollguard.commitment.ApplicableCommitment
import com.scrollguard.commitment.ChallengeCompletionStatus
import com.scrollguard.commitment.CommitmentChallengeEngine
import com.scrollguard.commitment.CommitmentChallengeUiState
import com.scrollguard.commitment.CommitmentVerificationMode
import com.scrollguard.commitment.CommitmentVerificationPrefs
import com.scrollguard.commitment.DefaultCommitmentOperationDelegate
import com.scrollguard.commitment.RequestedOperation
import com.scrollguard.databinding.ActivityPinBinding
import com.scrollguard.motivation.MotivationRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PinActivity : AppCompatActivity() {

    companion object {
        private const val ANSWER_CHECK_DELAY_MS = 350L

        /** Verification-only mode (e.g. loosening an active per-app rule): returns RESULT_OK and
         *  does NOT end the Focus session. */
        const val EXTRA_VERIFY_ONLY = "extra_verify_only"
        const val EXTRA_OPERATION = "extra_operation"
        const val EXTRA_PACKAGE_NAME = "extra_package_name"
        const val EXTRA_RULE_TYPE = "extra_rule_type"
        const val EXTRA_DESCRIPTION = "extra_description"

        fun createIntent(
            context: Context,
            operation: RequestedOperation,
            packageName: String? = null,
            ruleType: String? = null,
            description: String = ""
        ): Intent = Intent(context, PinActivity::class.java).apply {
            putExtra(EXTRA_OPERATION, operation.name)
            putExtra(EXTRA_VERIFY_ONLY, operation != RequestedOperation.END_FOCUS_SESSION)
            if (packageName != null) putExtra(EXTRA_PACKAGE_NAME, packageName)
            if (ruleType != null) putExtra(EXTRA_RULE_TYPE, ruleType)
            if (description.isNotEmpty()) putExtra(EXTRA_DESCRIPTION, description)
        }
    }

    private lateinit var binding: ActivityPinBinding
    private val checkHandler = Handler(Looper.getMainLooper())
    private var pendingCheck: Runnable? = null
    private lateinit var digitButtons: List<Button>
    private var finishedAlready = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPinBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdge(binding.root)

        val commitment = resolveCommitment()
        val mode = CommitmentVerificationPrefs.getMode(this)

        // Never force verification if user explicitly opted out (and never bypass parent policy)
        if (mode == CommitmentVerificationMode.OFF) {
            if (!DefaultCommitmentOperationDelegate.isParentManaged(this, commitment)) {
                DefaultCommitmentOperationDelegate.executeAuthorizedOperation(this, commitment)
                setResult(RESULT_OK)
            } else {
                setResult(RESULT_CANCELED)
            }
            finish()
            return
        }

        binding.tvHeader.text = when (commitment.operation) {
            RequestedOperation.END_FOCUS_SESSION -> getString(R.string.admin_access)
            else -> getString(R.string.commitment_verify_rule_title)
        }

        digitButtons = listOf(
            binding.btn0, binding.btn1, binding.btn2, binding.btn3,
            binding.btn4, binding.btn5, binding.btn6, binding.btn7,
            binding.btn8, binding.btn9
        )

        digitButtons.forEachIndexed { digit, btn ->
            btn.setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                val st = CommitmentChallengeEngine.state.value
                if (st.retrySecondsRemaining > 0L) return@setOnClickListener
                CommitmentChallengeEngine.appendDigit(this, ('0' + digit))
                val updated = CommitmentChallengeEngine.state.value
                if (updated.currentInput.length >= updated.expectedAnswerLength) {
                    scheduleAnswerCheck()
                }
            }
        }

        binding.btnDel.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            cancelPendingCheck()
            CommitmentChallengeEngine.deleteDigit(this)
        }

        binding.btnCancel.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            cancelPendingCheck()
            CommitmentChallengeEngine.continueFocusing(this)
        }

        binding.btnContinueFocusing.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            cancelPendingCheck()
            CommitmentChallengeEngine.continueFocusing(this)
        }

        binding.btnAccessibleNext.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            CommitmentChallengeEngine.completeAccessibleStage(this)
        }

        // Prewarm the 5,000-message library off the main thread, then start or restore state
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                MotivationRepository.prewarmCommitmentLibrary(applicationContext)
            }
            CommitmentChallengeEngine.startOrRestore(
                context = applicationContext,
                requested = commitment,
                accessibleMode = (mode == CommitmentVerificationMode.ACCESSIBLE_MINDFUL_PAUSE)
            )
        }

        // Observe Antigravity interface contract StateFlow
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    CommitmentChallengeEngine.state.collect { render(it) }
                }
                launch {
                    while (isActive) {
                        delay(1000L)
                        CommitmentChallengeEngine.tick(applicationContext)
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        cancelPendingCheck()
        super.onDestroy()
    }

    private fun resolveCommitment(): ApplicableCommitment {
        val opName = intent.getStringExtra(EXTRA_OPERATION)
        val op = opName?.let { runCatching { RequestedOperation.valueOf(it) }.getOrNull() }
            ?: if (intent.getBooleanExtra(EXTRA_VERIFY_ONLY, false)) {
                RequestedOperation.REDUCE_COMMITMENT
            } else {
                RequestedOperation.END_FOCUS_SESSION
            }
        return ApplicableCommitment(
            operation = op,
            packageName = intent.getStringExtra(EXTRA_PACKAGE_NAME),
            ruleType = intent.getStringExtra(EXTRA_RULE_TYPE),
            description = intent.getStringExtra(EXTRA_DESCRIPTION) ?: ""
        )
    }

    private fun scheduleAnswerCheck() {
        cancelPendingCheck()
        val check = Runnable {
            val result = CommitmentChallengeEngine.submitAnswer(applicationContext)
            if (result is AnswerValidationResult.Incorrect) {
                Toast.makeText(this, getString(R.string.pin_failure), Toast.LENGTH_SHORT).show()
            }
        }
        pendingCheck = check
        checkHandler.postDelayed(check, ANSWER_CHECK_DELAY_MS)
    }

    private fun cancelPendingCheck() {
        pendingCheck?.let { checkHandler.removeCallbacks(it) }
        pendingCheck = null
    }

    private fun render(state: CommitmentChallengeUiState) {
        if (finishedAlready) return

        when (state.completionState) {
            ChallengeCompletionStatus.COMPLETED -> {
                finishedAlready = true
                setResult(RESULT_OK)
                if (state.requestedOperation == RequestedOperation.END_FOCUS_SESSION) {
                    Toast.makeText(this, getString(R.string.pin_success), Toast.LENGTH_SHORT).show()
                }
                TransitionUtil.finishWithFade(this)
                return
            }
            ChallengeCompletionStatus.CANCELLED -> {
                finishedAlready = true
                setResult(RESULT_CANCELED)
                TransitionUtil.finishWithFade(this)
                return
            }
            ChallengeCompletionStatus.EXPIRED_NATURALLY -> {
                finishedAlready = true
                Toast.makeText(this, getString(R.string.commitment_expired_naturally), Toast.LENGTH_SHORT).show()
                setResult(RESULT_CANCELED)
                TransitionUtil.finishWithFade(this)
                return
            }
            ChallengeCompletionStatus.IN_PROGRESS -> Unit
        }

        binding.tvStepProgress.text = getString(
            R.string.commitment_step_format, state.questionNumber, state.totalQuestions
        )
        binding.progressSteps.max = state.totalQuestions
        binding.progressSteps.progress = state.questionNumber

        val focusSec = state.remainingFocusDurationSeconds
        if (focusSec != null && focusSec > 0L) {
            val mins = focusSec / 60
            val secs = focusSec % 60
            binding.tvFocusRemaining.text = getString(
                R.string.commitment_remaining_focus_format,
                String.format("%02d:%02d", mins, secs)
            )
            binding.tvFocusRemaining.visibility = View.VISIBLE
        } else {
            binding.tvFocusRemaining.visibility = View.GONE
        }

        binding.tvMessageCategory.text = state.messageCategory
        binding.tvMessageHeadline.text = state.currentHeadline
        binding.tvMessageSupporting.text = state.currentSupportingMessage

        val reflection = state.currentReflectionQuestion
        if (!reflection.isNullOrBlank()) {
            binding.tvReflectionQuestion.text = reflection
            binding.tvReflectionQuestion.visibility = View.VISIBLE
        } else {
            binding.tvReflectionQuestion.visibility = View.GONE
        }

        if (state.isAccessibleMode) {
            binding.tvTask.visibility = View.GONE
            binding.tvDots.visibility = View.GONE
            binding.tvCooldown.visibility = View.GONE
            binding.gridKeypad.visibility = View.GONE
            binding.btnAccessibleNext.visibility = View.VISIBLE
            binding.btnAccessibleNext.text = getString(
                R.string.commitment_accessible_next, state.questionNumber, state.totalQuestions
            )
        } else {
            binding.tvTask.visibility = View.VISIBLE
            binding.tvDots.visibility = View.VISIBLE
            binding.gridKeypad.visibility = View.VISIBLE
            binding.btnAccessibleNext.visibility = View.GONE

            binding.tvTask.text = state.currentExpression
            val len = state.expectedAnswerLength.coerceAtLeast(1)
            binding.tvDots.text = state.currentInput
                .padEnd(len, '○')
                .chunked(1)
                .joinToString(" ")

            val cooldown = state.retrySecondsRemaining
            if (cooldown > 0L) {
                binding.tvCooldown.visibility = View.VISIBLE
                binding.tvCooldown.text = getString(R.string.commitment_retry_cooldown_format, cooldown)
                setKeypadEnabled(false)
            } else {
                binding.tvCooldown.visibility = View.GONE
                setKeypadEnabled(true)
            }
        }
    }

    private fun setKeypadEnabled(enabled: Boolean) {
        digitButtons.forEach { it.isEnabled = enabled }
        binding.btnDel.isEnabled = enabled
    }
}
