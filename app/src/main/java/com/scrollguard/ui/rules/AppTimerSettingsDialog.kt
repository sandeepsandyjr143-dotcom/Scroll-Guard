package com.scrollguard.ui.rules

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.scrollguard.R
import com.scrollguard.apps.InstalledAppRepository
import com.scrollguard.databinding.DialogAppTimerSettingsBinding
import com.scrollguard.engine.AppRule
import com.scrollguard.engine.RuleType
import com.scrollguard.parental.ParentAppPolicy
import com.scrollguard.parental.SyncEngine
import com.scrollguard.rules.AppRulesRepository
import com.scrollguard.rules.RuleWriteResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Controller and presenter for the per-app timer configuration dialog (contract §5.1 & Phase D).
 *
 * Supports both PERSONAL (local self-control / child) and PARENT (remote parental management) modes.
 * In PERSONAL mode, "Always blocked" (ImmediateBlock) is strictly removed and hidden as it is parent-only.
 */
class AppTimerSettingsDialog(
    private val context: Context,
    private val scope: CoroutineScope,
    val packageName: String,
    val appName: String,
    val mode: Mode,
    private val familyId: String? = null,
    private val initialRule: AppRule? = null,
    private val initialEnabled: Boolean = true,
    private val onSaved: (() -> Unit)? = null,
    private val onLaunchVerification: ((onVerified: () -> Unit) -> Unit)? = null
) {
    enum class Mode { PERSONAL, PARENT }

    val binding: DialogAppTimerSettingsBinding =
        DialogAppTimerSettingsBinding.inflate(LayoutInflater.from(context))
    var dialog: AlertDialog? = null
        private set

    var usageMinutes: Int = 10
    var cooldownMinutes: Int = 2
    var dailyAllowanceMinutes: Int = 60

    init {
        setupViews()
    }

    private fun setupViews() {
        // App identity
        binding.tvDialogAppName.text = appName
        binding.tvDialogAppPackage.text = packageName
        val icon = InstalledAppRepository.loadIcon(context, packageName)
        if (icon != null) {
            binding.ivDialogAppIcon.setImageDrawable(icon)
        } else {
            binding.ivDialogAppIcon.setImageResource(android.R.drawable.sym_def_app_icon)
        }

        binding.swRestrictionEnabled.isChecked = initialEnabled

        // Visibility based on mode:
        // Core rejects ImmediateBlock from personal source with SOURCE_NOT_ALLOWED.
        if (mode == Mode.PERSONAL) {
            binding.rbAlwaysBlocked.visibility = View.GONE
        } else {
            binding.rbAlwaysBlocked.visibility = View.VISIBLE
        }

        // Initialize values from initialRule
        when (initialRule) {
            is AppRule.UsageCycle -> {
                usageMinutes = (initialRule.usageAllowanceMs / 60_000L).toInt().coerceIn(1, 1440)
                cooldownMinutes = (initialRule.cooldownMs / 60_000L).toInt().coerceIn(1, 1440)
                binding.rbRepeatingCycle.isChecked = true
            }
            is AppRule.DailyAllowance -> {
                dailyAllowanceMinutes = (initialRule.allowanceMs / 60_000L).toInt().coerceIn(1, 1440)
                binding.rbDailyAllowance.isChecked = true
            }
            is AppRule.ImmediateBlock -> {
                if (mode == Mode.PARENT) {
                    binding.rbAlwaysBlocked.isChecked = true
                }
            }
            else -> {
                binding.rbRepeatingCycle.isChecked = true
            }
        }

        updateSteppersDisplay()
        updateRuleExplanations()

        binding.rgRuleType.setOnCheckedChangeListener { _, _ ->
            updateSteppersDisplay()
            updateRuleExplanations()
        }

        // Usage minutes steppers
        binding.btnUsageMinus.setOnClickListener {
            if (binding.rbRepeatingCycle.isChecked) {
                usageMinutes = stepDown(usageMinutes)
            } else {
                dailyAllowanceMinutes = stepDown(dailyAllowanceMinutes)
            }
            updateSteppersDisplay()
            updateRuleExplanations()
        }

        binding.btnUsagePlus.setOnClickListener {
            if (binding.rbRepeatingCycle.isChecked) {
                usageMinutes = stepUp(usageMinutes)
            } else {
                dailyAllowanceMinutes = stepUp(dailyAllowanceMinutes)
            }
            updateSteppersDisplay()
            updateRuleExplanations()
        }

        // Block duration steppers
        binding.btnBlockMinus.setOnClickListener {
            cooldownMinutes = (cooldownMinutes - 1).coerceAtLeast(1)
            updateSteppersDisplay()
            updateRuleExplanations()
        }

        binding.btnBlockPlus.setOnClickListener {
            cooldownMinutes = (cooldownMinutes + 1).coerceAtMost(1440)
            updateSteppersDisplay()
            updateRuleExplanations()
        }

        // Cancel
        binding.btnDialogCancel.setOnClickListener {
            dialog?.dismiss()
        }

        // Save
        binding.btnDialogSave.setOnClickListener {
            handleSave()
        }
    }

    private fun updateSteppersDisplay() {
        if (binding.rbRepeatingCycle.isChecked) {
            binding.layoutAllowedUsage.visibility = View.VISIBLE
            binding.tvAllowedUsageLabel.text = context.getString(R.string.allowed_usage_minutes)
            binding.tvAllowedMinutes.text = usageMinutes.toString()
            binding.layoutBlockDuration.visibility = View.VISIBLE
            binding.tvBlockMinutes.text = cooldownMinutes.toString()
        } else if (binding.rbDailyAllowance.isChecked) {
            binding.layoutAllowedUsage.visibility = View.VISIBLE
            binding.tvAllowedUsageLabel.text = context.getString(R.string.set_daily_limit)
            binding.tvAllowedMinutes.text = dailyAllowanceMinutes.toString()
            binding.layoutBlockDuration.visibility = View.GONE
        } else {
            // Always blocked
            binding.layoutAllowedUsage.visibility = View.GONE
            binding.layoutBlockDuration.visibility = View.GONE
        }
    }

    private fun updateRuleExplanations() {
        val explanation = when {
            binding.rbRepeatingCycle.isChecked -> {
                if (mode == Mode.PERSONAL) {
                    context.getString(R.string.rule_cycle_personal_explanation, appName, usageMinutes, cooldownMinutes)
                } else {
                    context.getString(R.string.rule_cycle_explanation, appName, usageMinutes, cooldownMinutes)
                }
            }
            binding.rbDailyAllowance.isChecked -> {
                if (mode == Mode.PERSONAL) {
                    context.getString(R.string.rule_daily_personal_explanation, appName, dailyAllowanceMinutes)
                } else {
                    context.getString(R.string.rule_daily_explanation, appName, dailyAllowanceMinutes)
                }
            }
            else -> {
                context.getString(R.string.rule_immediate_explanation, appName)
            }
        }
        binding.tvRuleExplanation.text = explanation
    }

    fun handleSave() {
        binding.tvDialogError.visibility = View.GONE
        if (mode == Mode.PERSONAL) {
            savePersonalRule(force = false)
        } else {
            saveParentRule()
        }
    }

    private fun savePersonalRule(force: Boolean) {
        scope.launch {
            if (!binding.swRestrictionEnabled.isChecked) {
                // Removing existing rule
                val ruleType = if (binding.rbRepeatingCycle.isChecked) RuleType.USAGE_CYCLE else RuleType.DAILY_ALLOWANCE
                val result = AppRulesRepository.removePersonalRule(context, packageName, ruleType, force = force)
                handlePersonalRuleResult(result, onRetryWithForce = { savePersonalRule(force = true) })
                return@launch
            }

            val rule: AppRule = if (binding.rbRepeatingCycle.isChecked) {
                AppRule.UsageCycle(usageMinutes * 60_000L, cooldownMinutes * 60_000L)
            } else {
                AppRule.DailyAllowance(dailyAllowanceMinutes * 60_000L)
            }

            val result = AppRulesRepository.setPersonalRule(context, packageName, appName, rule, force = force)
            handlePersonalRuleResult(result, onRetryWithForce = { savePersonalRule(force = true) })
        }
    }

    private fun handlePersonalRuleResult(result: RuleWriteResult, onRetryWithForce: () -> Unit) {
        when (result) {
            is RuleWriteResult.Saved -> {
                dialog?.dismiss()
                onSaved?.invoke()
            }
            is RuleWriteResult.Invalid -> {
                val errorMsg = result.errors.joinToString("\n") { it.toUserMessage() }
                binding.tvDialogError.text = errorMsg
                binding.tvDialogError.visibility = View.VISIBLE
            }
            is RuleWriteResult.RequiresVerification -> {
                if (onLaunchVerification != null) {
                    onLaunchVerification.invoke {
                        onRetryWithForce()
                    }
                } else {
                    binding.tvDialogError.text = "PIN verification required to modify active restriction."
                    binding.tvDialogError.visibility = View.VISIBLE
                }
            }
            is RuleWriteResult.Failed -> {
                binding.tvDialogError.text = result.message
                binding.tvDialogError.visibility = View.VISIBLE
            }
        }
    }

    private fun saveParentRule() {
        val fid = familyId
        if (fid.isNullOrBlank()) {
            binding.tvDialogError.text = context.getString(R.string.error_family_id_missing)
            binding.tvDialogError.visibility = View.VISIBLE
            return
        }

        val cycle = if (binding.rbRepeatingCycle.isChecked) {
            AppRule.UsageCycle(usageMinutes * 60_000L, cooldownMinutes * 60_000L)
        } else null

        val dailyLimit = if (binding.rbDailyAllowance.isChecked) {
            dailyAllowanceMinutes * 60
        } else null

        val blockNow = binding.rbAlwaysBlocked.isChecked

        val policy = ParentAppPolicy(
            packageName = packageName,
            label = appName,
            enabled = binding.swRestrictionEnabled.isChecked,
            dailyLimitSeconds = dailyLimit,
            cycle = cycle,
            schedule = null,
            blockNow = blockNow
        )

        scope.launch {
            val syncEngine = SyncEngine(context)
            val result = syncEngine.writeAppPolicy(fid, policy)
            if (result.isSuccess) {
                dialog?.dismiss()
                onSaved?.invoke()
            } else {
                val errMsg = result.exceptionOrNull()?.message ?: context.getString(R.string.error_generic_retry)
                binding.tvDialogError.text = errMsg
                binding.tvDialogError.visibility = View.VISIBLE
            }
        }
    }

    fun show(): AlertDialog {
        val alert = MaterialAlertDialogBuilder(context)
            .setView(binding.root)
            .setCancelable(true)
            .create()
        dialog = alert
        alert.show()
        return alert
    }

    /**
     * Minute stepper: 1-minute steps up to 5, then snaps to multiples of 5 (device finding: a
     * flat +/-5 from 1 gave 6, 11, 16 and made 10 or 15 unreachable).
     */
    private fun stepUp(v: Int): Int = (if (v < 5) v + 1 else (v / 5 + 1) * 5).coerceAtMost(1440)

    private fun stepDown(v: Int): Int = when {
        v <= 5 -> v - 1
        v % 5 != 0 -> v / 5 * 5
        else -> v - 5
    }.coerceAtLeast(1)
}
