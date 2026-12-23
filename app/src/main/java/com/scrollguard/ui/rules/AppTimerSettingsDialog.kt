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
    /** Weakening an active personal block: the host confirms (or runs the voluntary commitment
     *  challenge for [operation]) and then calls onVerified to save with force = true. */
    private val onLaunchVerification: ((operation: com.scrollguard.commitment.CommitmentOperation, onVerified: () -> Unit) -> Unit)? = null,
    private val onParentSave: ((ParentAppPolicy) -> Unit)? = null
) {
    enum class Mode { PERSONAL, PARENT }

    val binding: DialogAppTimerSettingsBinding =
        DialogAppTimerSettingsBinding.inflate(LayoutInflater.from(context))
    var dialog: AlertDialog? = null
        private set

    var usageMinutes: Int = 10
    var cooldownMinutes: Int = 2
    var dailyAllowanceMinutes: Int = 60

    // Editor ceilings: 180 min, or a longer value the rule was already saved with (never truncated).
    private var usageCeiling = MinuteDuration.EDITOR_MAX
    private var cooldownCeiling = MinuteDuration.EDITOR_MAX
    private var dailyCeiling = MinuteDuration.EDITOR_MAX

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
                usageMinutes = (initialRule.usageAllowanceMs / 60_000L).toInt().coerceAtLeast(1)
                cooldownMinutes = (initialRule.cooldownMs / 60_000L).toInt().coerceAtLeast(1)
                usageCeiling = MinuteDuration.ceilingFor(usageMinutes)
                cooldownCeiling = MinuteDuration.ceilingFor(cooldownMinutes)
                binding.rbRepeatingCycle.isChecked = true
            }
            is AppRule.DailyAllowance -> {
                dailyAllowanceMinutes = (initialRule.allowanceMs / 60_000L).toInt().coerceAtLeast(1)
                dailyCeiling = MinuteDuration.ceilingFor(dailyAllowanceMinutes)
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

        // Steppers: exactly ±1 minute (1..180), press-and-hold repeats, tap the value to type it.
        bindStepper(binding.btnUsageMinus, -1) { adjustUsage(it) }
        bindStepper(binding.btnUsagePlus, +1) { adjustUsage(it) }
        bindStepper(binding.btnBlockMinus, -1) { delta ->
            cooldownMinutes = MinuteDuration.clamp(cooldownMinutes + delta, cooldownCeiling)
        }
        bindStepper(binding.btnBlockPlus, +1) { delta ->
            cooldownMinutes = MinuteDuration.clamp(cooldownMinutes + delta, cooldownCeiling)
        }
        binding.tvAllowedMinutes.setOnClickListener {
            if (binding.rbRepeatingCycle.isChecked) {
                promptMinutes(usageMinutes, usageCeiling) { usageMinutes = it }
            } else {
                promptMinutes(dailyAllowanceMinutes, dailyCeiling) { dailyAllowanceMinutes = it }
            }
        }
        binding.tvBlockMinutes.setOnClickListener {
            promptMinutes(cooldownMinutes, cooldownCeiling) { cooldownMinutes = it }
        }

        // Cancel
        binding.btnDialogCancel.setOnClickListener {
            dialog?.dismiss()
        }

        // Save
        binding.btnDialogSave.setOnClickListener {
            handleSave()
        }

        // One More Minute progressive penalty toggle (UI contract ready for backend engine)
        val ommPrefs = context.getSharedPreferences("minutemine_one_more_minute_prefs", Context.MODE_PRIVATE)
        if (mode == Mode.PERSONAL) {
            val ommOn = ommPrefs.getBoolean("enabled_$packageName", false)
            binding.swOneMoreMinute.isChecked = ommOn
            binding.cbOmmVibration.isChecked = ommPrefs.getBoolean("vib_$packageName", true)
            binding.layoutOneMoreMinuteDetails.visibility = if (ommOn) View.VISIBLE else View.GONE
            binding.swOneMoreMinute.setOnCheckedChangeListener { v, checked ->
                v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                binding.layoutOneMoreMinuteDetails.visibility = if (checked) View.VISIBLE else View.GONE
                ommPrefs.edit().putBoolean("enabled_$packageName", checked).apply()
            }
            binding.cbOmmVibration.setOnCheckedChangeListener { _, checked ->
                ommPrefs.edit().putBoolean("vib_$packageName", checked).apply()
            }
        } else {
            binding.dividerOneMoreMinute.visibility = View.GONE
            binding.rowOneMoreMinuteHeader.visibility = View.GONE
            binding.layoutOneMoreMinuteDetails.visibility = View.GONE
        }
    }

    private fun updateSteppersDisplay() {
        if (binding.rbRepeatingCycle.isChecked) {
            binding.layoutAllowedUsage.visibility = View.VISIBLE
            binding.tvAllowedUsageLabel.text = context.getString(R.string.allowed_usage_minutes)
            binding.tvAllowedMinutes.text = MinuteDuration.format(usageMinutes)
            binding.layoutBlockDuration.visibility = View.VISIBLE
            binding.tvBlockMinutes.text = MinuteDuration.format(cooldownMinutes)
        } else if (binding.rbDailyAllowance.isChecked) {
            binding.layoutAllowedUsage.visibility = View.VISIBLE
            binding.tvAllowedUsageLabel.text = context.getString(R.string.set_daily_limit)
            binding.tvAllowedMinutes.text = MinuteDuration.format(dailyAllowanceMinutes)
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
                    context.getString(R.string.rule_cycle_personal_explanation, appName, MinuteDuration.format(usageMinutes), MinuteDuration.format(cooldownMinutes))
                } else {
                    context.getString(R.string.rule_cycle_explanation, appName, MinuteDuration.format(usageMinutes), MinuteDuration.format(cooldownMinutes))
                }
            }
            binding.rbDailyAllowance.isChecked -> {
                if (mode == Mode.PERSONAL) {
                    context.getString(R.string.rule_daily_personal_explanation, appName, MinuteDuration.format(dailyAllowanceMinutes))
                } else {
                    context.getString(R.string.rule_daily_explanation, appName, MinuteDuration.format(dailyAllowanceMinutes))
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

    /** One write at a time: a double tap must not issue two writes or two success messages. */
    private var saving = false

    private fun setSaving(value: Boolean) {
        saving = value
        binding.btnDialogSave.isEnabled = !value
    }

    private fun savePersonalRule(force: Boolean) {
        if (saving) return
        setSaving(true)
        scope.launch {
            try { savePersonalRuleNow(force) } finally { setSaving(false) }
        }
    }

    private suspend fun savePersonalRuleNow(force: Boolean) {
        run {
            if (!binding.swRestrictionEnabled.isChecked) {
                // Switch OFF = no personal restriction for this app: every personal rule type goes
                // (deleting only the selected radio's type left other personal rules active).
                val result = AppRulesRepository.disablePersonalRules(context, packageName, force = force)
                handlePersonalRuleResult(result, onRetryWithForce = { savePersonalRule(force = true) }, disabled = true)
                return
            }

            val rule: AppRule = if (binding.rbRepeatingCycle.isChecked) {
                AppRule.UsageCycle(usageMinutes * 60_000L, cooldownMinutes * 60_000L)
            } else {
                AppRule.DailyAllowance(dailyAllowanceMinutes * 60_000L)
            }

            val result = AppRulesRepository.setPersonalRule(context, packageName, appName, rule, force = force)
            handlePersonalRuleResult(result, onRetryWithForce = { savePersonalRule(force = true) }, pendingRule = rule)
        }
    }

    private fun handlePersonalRuleResult(
        result: RuleWriteResult, onRetryWithForce: () -> Unit, disabled: Boolean = false, pendingRule: AppRule? = null
    ) {
        when (result) {
            is RuleWriteResult.Saved -> {
                dialog?.dismiss()
                onSaved?.invoke()
                if (disabled) notifyStillRestricted()
            }
            is RuleWriteResult.Invalid -> {
                val errorMsg = result.errors.joinToString("\n") { it.toUserMessage() }
                binding.tvDialogError.text = errorMsg
                binding.tvDialogError.visibility = View.VISIBLE
            }
            is RuleWriteResult.RequiresVerification -> {
                if (onLaunchVerification != null) {
                    // The requested change is carried by the operation (persisted with the
                    // challenge) — nothing is written until verification succeeds.
                    val op = if (disabled) com.scrollguard.commitment.CommitmentOperation.DisablePersonalRule(packageName)
                        else com.scrollguard.commitment.CommitmentOperation.LoosenPersonalRule(packageName, appName, pendingRule)
                    if (com.scrollguard.commitment.CommitmentSettings.isEnabled(context)) {
                        // The challenge applies the change itself; this editor must not stay open
                        // with a second Save that could race it.
                        dialog?.dismiss()
                        onLaunchVerification.invoke(op) { }
                    } else {
                        onLaunchVerification.invoke(op) { onRetryWithForce() }
                    }
                } else {
                    binding.tvDialogError.setText(R.string.core_rule_loosen_title)
                    binding.tvDialogError.visibility = View.VISIBLE
                }
            }
            is RuleWriteResult.Failed -> {
                binding.tvDialogError.text = result.message
                binding.tvDialogError.visibility = View.VISIBLE
            }
        }
    }

    /** The personal rule is gone, but a separate policy may still block the app: say which one,
     *  so "disappeared from Managed Apps" is never read as "no longer restricted". */
    private fun notifyStillRestricted() {
        val sources = com.scrollguard.rules.AppPolicyRepository.view(context, packageName).activeRestrictions
        val msg = when {
            com.scrollguard.engine.PolicyResolver.Source.PARENT in sources ->
                context.getString(R.string.core_rule_off_still_parent, appName)
            com.scrollguard.engine.PolicyResolver.Source.FOCUS_SESSION in sources ->
                context.getString(R.string.core_rule_off_still_focus, appName)
            else -> null
        }
        msg?.let { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_LONG).show() }
    }

    private fun saveParentRule() {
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

        if (onParentSave != null) {
            dialog?.dismiss()
            onParentSave.invoke(policy)
            return
        }

        val fid = familyId
        if (saving) return
        if (fid.isNullOrBlank()) {
            binding.tvDialogError.text = context.getString(R.string.error_family_id_missing)
            binding.tvDialogError.visibility = View.VISIBLE
            return
        }

        setSaving(true)
        scope.launch {
            val result = try { SyncEngine(context).writeAppPolicy(fid, policy) } finally { setSaving(false) }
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

    private fun adjustUsage(delta: Int) {
        if (binding.rbRepeatingCycle.isChecked) {
            usageMinutes = MinuteDuration.clamp(usageMinutes + delta, usageCeiling)
        } else {
            dailyAllowanceMinutes = MinuteDuration.clamp(dailyAllowanceMinutes + delta, dailyCeiling)
        }
    }

    /**
     * ±1 minute per tap (device finding: fixed 5-minute steps made values like 7 or 47
     * unreachable). Holding the button repeats, accelerating after a second, so 1 → 180 stays
     * quick without coarse increments.
     */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun bindStepper(button: View, direction: Int, apply: (Int) -> Unit) {
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        var repeats = 0
        val repeater = object : Runnable {
            override fun run() {
                repeats++
                apply(direction)
                refresh()
                handler.postDelayed(this, if (repeats > 10) 40L else 110L)
            }
        }
        button.setOnClickListener { apply(direction); refresh() }
        button.setOnLongClickListener {
            repeats = 0
            handler.post(repeater)
            true
        }
        button.setOnTouchListener { _, ev ->
            if (ev.actionMasked == android.view.MotionEvent.ACTION_UP ||
                ev.actionMasked == android.view.MotionEvent.ACTION_CANCEL
            ) handler.removeCallbacks(repeater)
            false
        }
    }

    private fun refresh() {
        updateSteppersDisplay()
        updateRuleExplanations()
    }

    /** Direct numeric entry, validated to whole minutes in 1..[ceiling]. */
    private fun promptMinutes(current: Int, ceiling: Int, onValid: (Int) -> Unit) {
        val input = android.widget.EditText(context).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(current.toString())
            setSelection(text.length)
            hint = context.getString(R.string.core_minutes_range_hint, MinuteDuration.MIN, ceiling)
        }
        val pad = (20 * context.resources.displayMetrics.density).toInt()
        val box = android.widget.FrameLayout(context).apply { setPadding(pad, pad / 2, pad, 0); addView(input) }
        val dlg = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.core_enter_minutes_title)
            .setView(box)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val v = MinuteDuration.parse(input.text?.toString(), ceiling)
                if (v == null) {
                    input.error = context.getString(R.string.core_minutes_range_error, MinuteDuration.MIN, ceiling)
                } else {
                    onValid(v)
                    refresh()
                    dlg.dismiss()
                }
            }
        }
        dlg.show()
    }
}
