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
import com.scrollguard.commitment.GeneralKnowledgeQuestion
import com.scrollguard.commitment.GeneralKnowledgeQuestions
import com.scrollguard.commitment.SubmitResult
import com.scrollguard.databinding.ActivityPinBinding
import com.scrollguard.motivation.CommitmentCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Host for the voluntary five-stage commitment challenge.
 * Arithmetic mode presents 3 arithmetic questions (1 add, 1 sub, 1 mul) + 2 general-knowledge
 * multiple-choice questions, each paired with a distinct offline psychological message, followed
 * by a respectful final trust confirmation ("We trust you.").
 */
class PinActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_OPERATION = "extra_commitment_operation"
        const val EXTRA_EXPIRED = "extra_commitment_expired"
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
    private var gkStageMap: Map<Int, GeneralKnowledgeQuestion> = emptyMap()
    private val checkHandler = Handler(Looper.getMainLooper())
    private var pendingCheck: Runnable? = null
    private lateinit var digitButtons: List<android.widget.Button>
    private lateinit var gkButtons: List<android.widget.Button>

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
        gkButtons = listOf(binding.btnGkOption0, binding.btnGkOption1, binding.btnGkOption2, binding.btnGkOption3)
        gkButtons.forEachIndexed { idx, btn ->
            btn.setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onGkChoice(idx)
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
        binding.btnCancel.setOnClickListener { continueFocusing() }
        binding.btnContinueFocusing.setOnClickListener { continueFocusing() }
        binding.btnKeepMyLimit.setOnClickListener { continueFocusing() }
        binding.btnConfirmChange.setOnClickListener {
            setResult(RESULT_OK)
            TransitionUtil.finishWithFade(this)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = continueFocusing()
        })

        lifecycleScope.launch {
            if (!withContext(Dispatchers.IO) { CommitmentRepository.stillRequired(applicationContext, operation) }) {
                finishExpired(); return@launch
            }
            val loaded = CommitmentRepository.startOrResume(applicationContext, operation)
            state = loaded
            initGkStages(loaded)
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

    override fun onDestroy() {
        pendingCheck?.let { checkHandler.removeCallbacks(it) }
        super.onDestroy()
    }

    private fun initGkStages(s: ChallengeState) {
        if (accessible) return
        // Pick 2 distinct stages (1 duplicate add/sub slot each, or deterministic shuffled slots) for GK MCQs
        // so the 5 stages present 1 add + 1 sub + 1 mul + 2 GK MCQs.
        val ops = s.questions.map { it.operation }
        val dupAddIdx = ops.indexOfLast { it == com.scrollguard.commitment.Operation.ADDITION }.coerceAtLeast(0)
        val dupSubIdx = ops.indexOfLast { it == com.scrollguard.commitment.Operation.SUBTRACTION }.coerceAtLeast(1)
        val two = GeneralKnowledgeQuestions.pickTwo(s.id)
        gkStageMap = mapOf(dupAddIdx to two[0], dupSubIdx to two[1])
    }

    private fun onDigit(digit: Int) {
        val s = state ?: return
        if (accessible || submitting || gkStageMap.containsKey(s.index)) return
        if (CommitmentChallenge.retrySecondsRemaining(s, SystemClock.elapsedRealtime()) > 0) return
        val len = s.current?.answer?.toString()?.length ?: return
        if (entered.length >= len) return
        entered += ('0' + digit)
        renderInput()
        if (entered.length == len) {
            pendingCheck?.let { checkHandler.removeCallbacks(it) }
            val run = Runnable { submit(entered.toIntOrNull()) }
            pendingCheck = run
            checkHandler.postDelayed(run, ANSWER_CHECK_DELAY_MS)
        }
    }

    private fun onGkChoice(choiceIdx: Int) {
        val s = state ?: return
        val gk = gkStageMap[s.index] ?: return
        if (submitting || CommitmentChallenge.retrySecondsRemaining(s, SystemClock.elapsedRealtime()) > 0) return
        val expected = s.current?.answer ?: return
        val mappedAnswer = if (choiceIdx == gk.correctIndex) expected else expected + 1
        submit(mappedAnswer)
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

    private fun submit(answer: Int?) {
        val s = state ?: return
        if (submitting) return
        submitting = true
        lifecycleScope.launch {
            val (next, result) = CommitmentRepository.submit(applicationContext, s, answer)
            state = next
            entered = ""
            submitting = false
            handleResult(result)
        }
    }

    private fun handleResult(result: SubmitResult) {
        when (result) {
            is SubmitResult.Completed -> showFinalTrustScreen()
            is SubmitResult.Correct -> {
                if (accessible) acknowledge()
                render()
            }
            is SubmitResult.Incorrect -> {
                val s = state
                if (s != null && gkStageMap.containsKey(s.index)) {
                    val refreshed = GeneralKnowledgeQuestions.pickSingle("${s.id}-${s.failures}")
                    gkStageMap = gkStageMap + (s.index to refreshed)
                }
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

    private fun continueFocusing() {
        pendingCheck?.let { checkHandler.removeCallbacks(it) }
        val s = state
        if (s != null) {
            lifecycleScope.launch { CommitmentRepository.cancel(applicationContext, s) }
        }
        setResult(RESULT_CANCELED)
        TransitionUtil.finishWithFade(this)
    }

    private fun finishExpired() {
        pendingCheck?.let { checkHandler.removeCallbacks(it) }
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

        val gk = if (!accessible) gkStageMap[s.index] else null
        if (accessible) {
            binding.tvTask.visibility = View.GONE
            binding.tvDots.visibility = View.GONE
            binding.gridKeypad.visibility = View.GONE
            binding.layoutGkOptions.visibility = View.GONE
            binding.btnAccessibleNext.visibility = View.VISIBLE
        } else if (gk != null) {
            binding.tvTask.visibility = View.VISIBLE
            binding.tvTask.text = gk.prompt
            binding.tvDots.visibility = View.GONE
            binding.gridKeypad.visibility = View.GONE
            binding.btnAccessibleNext.visibility = View.GONE
            binding.layoutGkOptions.visibility = View.VISIBLE
            gkButtons.forEachIndexed { idx, btn ->
                btn.text = gk.options.getOrElse(idx) { "" }
            }
        } else {
            binding.tvTask.visibility = View.VISIBLE
            binding.tvTask.text = s.current?.expression.orEmpty()
            binding.tvDots.visibility = View.VISIBLE
            binding.gridKeypad.visibility = View.VISIBLE
            binding.layoutGkOptions.visibility = View.GONE
            binding.btnAccessibleNext.visibility = View.GONE
            renderInput()
        }
        renderLockAndTimer()
    }

    private fun renderInput() {
        val len = state?.current?.answer?.toString()?.length ?: 2
        binding.tvDots.text = entered.padEnd(len, '○').chunked(1).joinToString(" ")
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
        digitButtons.forEach { it.isEnabled = !locked }
        binding.btnDel.isEnabled = !locked
        gkButtons.forEach { it.isEnabled = !locked }
        binding.btnAccessibleNext.isEnabled = !locked
    }
}
