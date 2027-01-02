package com.scrollguard.ui.sleep

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.snackbar.Snackbar
import com.scrollguard.MainActivity
import com.scrollguard.R
import com.scrollguard.TransitionUtil
import com.scrollguard.UsageStatsActivity
import com.scrollguard.applyEdgeToEdge
import com.scrollguard.databinding.ActivitySleepModeBinding
import com.scrollguard.tasks.TasksActivity

/**
 * Primary Sleep Mode configuration screen matching the approved visual benchmark.
 *
 * Uses [SleepPreferencesStore] for local preference persistence until Claude Code's
 * authoritative Sleep Mode enforcement and Free Time Wallet engine attaches.
 */
class SleepModeActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySleepModeBinding
    private lateinit var draft: SleepScheduleConfig
    private val weekdayButtons = mutableMapOf<Int, TextView>()
    private val repeatHandler = Handler(Looper.getMainLooper())
    private var saving = false

    private val applyTonightChallenge = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { r ->
        draft = SleepPreferencesStore.load(this)
        render()
        updateStatusBanner()
        if (r.resultCode == RESULT_OK && r.data?.getBooleanExtra(com.scrollguard.PinActivity.EXTRA_APPLIED, false) == true) {
            Snackbar.make(binding.root, R.string.sleep_change_applied_tonight, Snackbar.LENGTH_SHORT)
                .setAnchorView(binding.bottomNav)
                .show()
        }
    }

    /**
     * Ten-question verification for a weaker Sleep save (SleepSettingsGate). The saved settings
     * are untouched until the challenge succeeds and the change is confirmed; afterwards — applied,
     * cancelled or abandoned — the screen shows the saved state again.
     */
    private val sleepSettingsChallenge = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val applied = result.resultCode == RESULT_OK &&
            result.data?.getBooleanExtra(com.scrollguard.PinActivity.EXTRA_APPLIED, false) == true
        draft = SleepPreferencesStore.load(this)
        render()
        val error = result.data?.getStringExtra(com.scrollguard.PinActivity.EXTRA_ERROR)
        val msg = when {
            applied -> getString(if (draft.enabled) R.string.sleep_saved_ready else R.string.sleep_saved_disabled)
            error != null -> error
            else -> getString(R.string.core_sleep_change_kept)
        }
        Snackbar.make(binding.root, msg, Snackbar.LENGTH_LONG).setAnchorView(binding.bottomNav).show()
    }

    private fun confirmSleepWeakening(op: com.scrollguard.commitment.CommitmentOperation.ApplySleepSettings) {
        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(this, R.style.MinuteMine_BottomSheetDialog)
        val b = com.scrollguard.databinding.SheetSleepEndConfirmBinding.inflate(layoutInflater)
        sheet.setContentView(b.root)
        b.tvEndConfirmTitle.setText(
            if (draft.enabled) R.string.core_sleep_weaken_title else R.string.core_sleep_off_title
        )
        b.tvEndConfirmBody.setText(R.string.core_sleep_weaken_body)
        b.btnContinueSleeping.setText(R.string.core_sleep_weaken_keep)
        b.btnEndSleepVerify.setText(R.string.core_sleep_weaken_continue)
        var launched = false
        b.btnContinueSleeping.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            sheet.dismiss()
        }
        b.btnEndSleepVerify.setOnClickListener {
            launched = true
            sheet.dismiss()
            sleepSettingsChallenge.launch(com.scrollguard.PinActivity.intentFor(this, op))
        }
        sheet.setOnDismissListener {
            if (!launched) {
                draft = SleepPreferencesStore.load(this)
                render()
            }
        }
        sheet.show()
    }

    /** Core contract §2: weaker edits during a protected night wait for the next night. */
    private fun explainDeferredChanges() {
        com.scrollguard.sleep.SleepModeController.refresh()
        if (!com.scrollguard.sleep.SleepModeController.hasDeferredChangesTonight()) return
        AlertDialog.Builder(this)
            .setTitle(R.string.core_sleep_deferred_title)
            .setMessage(R.string.core_sleep_deferred_body)
            .setPositiveButton(R.string.core_sleep_deferred_keep, null)
            .setNegativeButton(R.string.core_sleep_deferred_apply) { _, _ ->
                applyTonightChallenge.launch(com.scrollguard.PinActivity.intentFor(this,
                    com.scrollguard.commitment.CommitmentOperation.ApplySleepChangeTonight))
            }
            .show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySleepModeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdge(binding.root)

        draft = SleepPreferencesStore.load(this)

        // Optional first-time Sleep Mode education (shown at most once)
        if (!draft.onboardingSeen) {
            SleepPreferencesStore.setOnboardingSeen(this, true)
            draft = draft.copy(onboardingSeen = true)
            startActivity(Intent(this, SleepOnboardingActivity::class.java))
        }

        buildWeekdaySelector()
        setupListeners()
        setupBottomNav()
        render()
        playSubtleBannerEntrance()
    }

    override fun onResume() {
        super.onResume()
        binding.bottomNav.selectedItemId = R.id.nav_sleep
        updateLivePill()
        updateStatusBanner()
    }

    private fun playSubtleBannerEntrance() {
        val scale = runCatching {
            android.provider.Settings.Global.getFloat(
                contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f
            )
        }.getOrDefault(1f)
        if (scale <= 0f) return
        binding.ivSleepBanner.alpha = 0.88f
        binding.ivSleepBanner.animate().alpha(1f).setDuration(260L).start()
    }

    private fun buildWeekdaySelector() {
        binding.rowWeekdays.removeAllViews()
        weekdayButtons.clear()
        val density = resources.displayMetrics.density
        val sizePx = (36 * density).toInt()
        for (isoDay in 1..7) {
            val wrapper = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, (48 * density).toInt(), 1f)
            }
            val pill = TextView(this).apply {
                layoutParams = FrameLayout.LayoutParams(sizePx, sizePx, Gravity.CENTER)
                gravity = Gravity.CENTER
                text = SleepTimeFormatter.dayShortLabel(isoDay)
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setBackgroundResource(R.drawable.bg_sleep_day_pill)
                contentDescription = SleepTimeFormatter.dayFullLabel(isoDay)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    val next = draft.activeDays.toMutableSet()
                    if (!next.add(isoDay)) {
                        if (next.size > 1) next.remove(isoDay)
                    }
                    draft = draft.copy(activeDays = next)
                    updateWeekdays()
                    updateScheduleSummary()
                    // Subtle press pulse
                    it.animate().scaleX(0.90f).scaleY(0.90f).setDuration(90L).withEndAction {
                        it.animate().scaleX(1f).scaleY(1f).setDuration(120L).start()
                    }.start()
                }
            }
            wrapper.addView(pill)
            binding.rowWeekdays.addView(wrapper)
            weekdayButtons[isoDay] = pill
        }
    }

    private fun setupListeners() {
        binding.switchSleepEnabled.setOnCheckedChangeListener { button, isChecked ->
            if (draft.enabled == isChecked) return@setOnCheckedChangeListener
            if (!isChecked) {
                // Turning Sleep off is gated at once (not only on Save): with verification on, the
                // switch stays ON and nothing is saved until the ten questions are completed.
                val saved = SleepPreferencesStore.load(this)
                val off = saved.copy(enabled = false)
                if (com.scrollguard.commitment.CommitmentSettings.isEnabled(this) &&
                    com.scrollguard.sleep.SleepSettingsGate.weakens(saved, off)) {
                    button.isChecked = true
                    showEndSleepConfirmationSheet(com.scrollguard.commitment.CommitmentOperation.ApplySleepSettings(
                        com.scrollguard.sleep.SleepSettingsGate.encode(off),
                        com.scrollguard.sleep.SleepSettingsGate.fingerprint(saved)))
                    return@setOnCheckedChangeListener
                }
            }
            button.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            draft = draft.copy(enabled = isChecked)
            updateLivePill()
        }

        binding.btnSleepHelp.setOnClickListener {
            startActivity(Intent(this, SleepOnboardingActivity::class.java))
        }

        binding.btnPickBedtime.setOnClickListener {
            SleepBottomSheets.showTimePicker(
                context = this,
                title = getString(R.string.sleep_choose_bedtime),
                initialMinutesOfDay = draft.bedtimeMinutes,
                durationProvider = { candidate -> draft.copy(bedtimeMinutes = candidate).durationMinutes() },
                onConfirmed = { mins ->
                    draft = draft.copy(bedtimeMinutes = mins)
                    render()
                }
            )
        }

        binding.btnPickWakeTime.setOnClickListener {
            SleepBottomSheets.showTimePicker(
                context = this,
                title = getString(R.string.sleep_choose_wakeup),
                initialMinutesOfDay = draft.wakeMinutes,
                durationProvider = { candidate -> draft.copy(wakeMinutes = candidate).durationMinutes() },
                onConfirmed = { mins ->
                    draft = draft.copy(wakeMinutes = mins)
                    render()
                }
            )
        }

        binding.btnFreeTimeInfo.setOnClickListener {
            SleepBottomSheets.showFreeTimeInfo(this, draft.freeTimeAllowanceMin)
        }

        bindRepeatableStepper(binding.btnFreeTimeMinus, -1)
        bindRepeatableStepper(binding.btnFreeTimePlus, +1)

        binding.tvFreeTimeValue.setOnClickListener { promptFreeTimeMinutes() }

        binding.rowAlwaysAllowed.setOnClickListener {
            SleepBottomSheets.showAlwaysAllowedApps(this, lifecycleScope, draft.extraAllowedPackages) { updated ->
                draft = draft.copy(extraAllowedPackages = updated)
                updateAllowedSummary()
            }
        }

        binding.rowBedtimeReminder.setOnClickListener {
            SleepBottomSheets.showBedtimeReminder(this, draft.bedtimeReminderMinBefore) { mins ->
                draft = draft.copy(bedtimeReminderMinBefore = mins)
                updateRowValues()
            }
        }

        binding.rowMorningProtection.setOnClickListener {
            SleepBottomSheets.showMorningProtection(this, draft.morningProtectionMin, draft.wakeMinutes) { mins ->
                draft = draft.copy(morningProtectionMin = mins)
                updateRowValues()
            }
        }

        binding.btnViewMorningReport.setOnClickListener {
            TransitionUtil.startWithFade(this, Intent(this, SleepMorningReportActivity::class.java))
        }

        binding.btnSaveSchedule.setOnClickListener { saveSchedule() }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun bindRepeatableStepper(button: View, direction: Int) {
        var repeats = 0
        val task = object : Runnable {
            override fun run() {
                repeats++
                stepFreeTime(direction)
                repeatHandler.postDelayed(this, if (repeats > 8) 65L else 130L)
            }
        }
        button.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            stepFreeTime(direction)
        }
        button.setOnLongClickListener {
            repeats = 0
            repeatHandler.post(task)
            true
        }
        button.setOnTouchListener { _, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                repeatHandler.removeCallbacks(task)
            }
            false
        }
    }

    private fun stepFreeTime(delta: Int) {
        val next = (draft.freeTimeAllowanceMin + delta).coerceIn(
            SleepPreferencesStore.MIN_FREE_TIME,
            SleepPreferencesStore.MAX_FREE_TIME
        )
        draft = draft.copy(freeTimeAllowanceMin = next)
        binding.tvFreeTimeValue.text = getString(R.string.sleep_min_format, next)
    }

    private fun promptFreeTimeMinutes() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(draft.freeTimeAllowanceMin.toString())
            setSelection(text.length)
            hint = "0–${SleepPreferencesStore.MAX_FREE_TIME}"
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val container = FrameLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(input) }
        AlertDialog.Builder(this)
            .setTitle(R.string.sleep_free_time_title)
            .setMessage(getString(R.string.sleep_free_time_entry_hint, SleepPreferencesStore.MAX_FREE_TIME))
            .setView(container)
            .setPositiveButton(R.string.sleep_confirm) { _, _ ->
                val v = input.text?.toString()?.toIntOrNull()
                if (v != null && v in SleepPreferencesStore.MIN_FREE_TIME..SleepPreferencesStore.MAX_FREE_TIME) {
                    draft = draft.copy(freeTimeAllowanceMin = v)
                    binding.tvFreeTimeValue.text = getString(R.string.sleep_min_format, v)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun saveSchedule() {
        if (saving) return
        if (!draft.isValid()) {
            Snackbar.make(binding.root, R.string.sleep_invalid_schedule, Snackbar.LENGTH_LONG).show()
            return
        }
        if (draft.enabled && !com.scrollguard.commitment.CommitmentSettings.hasExplicitChoice(this)) {
            // First Sleep schedule: choose ordinary limits or a commitment before anything is saved.
            com.scrollguard.commitment.CommitmentChoicePrompt.ensure(this) { saveSchedule() }
            return
        }
        saving = true
        binding.btnSaveSchedule.isEnabled = false
        val result = com.scrollguard.sleep.SleepSettingsGate.save(this, draft)
        binding.btnSaveSchedule.isEnabled = true
        saving = false
        if (result is com.scrollguard.sleep.SleepSettingsGate.SaveResult.NeedsVerification) {
            // Nothing was saved: Sleep (and every other setting) stays as it is until verified.
            confirmSleepWeakening(result.operation)
            return
        }
        val ok = result == com.scrollguard.sleep.SleepSettingsGate.SaveResult.Saved
        if (ok) {
            binding.btnSaveSchedule.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            val msg = if (draft.enabled) R.string.sleep_saved_ready else R.string.sleep_saved_disabled
            Snackbar.make(binding.root, msg, Snackbar.LENGTH_SHORT)
                .setAnchorView(binding.bottomNav)
                .show()
            updateLivePill()
            explainDeferredChanges()
        } else {
            Snackbar.make(binding.root, R.string.sleep_save_failed, Snackbar.LENGTH_LONG)
                .setAnchorView(binding.bottomNav)
                .show()
        }
    }

    private fun render() {
        binding.switchSleepEnabled.isChecked = draft.enabled
        binding.tvBedtimeValue.text = SleepTimeFormatter.formatMinutes(this, draft.bedtimeMinutes)
        binding.tvWakeValue.text = SleepTimeFormatter.formatMinutes(this, draft.wakeMinutes)
        binding.tvFreeTimeValue.text = getString(R.string.sleep_min_format, draft.freeTimeAllowanceMin)
        updateWeekdays()
        updateScheduleSummary()
        updateAllowedSummary()
        updateRowValues()
        updateLivePill()
        updateStatusBanner()
    }

    private fun updateWeekdays() {
        val selectedText = ContextCompat.getColor(this, R.color.mm_on_orange)
        val unselectedText = ContextCompat.getColor(this, R.color.sg_text_secondary)
        weekdayButtons.forEach { (isoDay, view) ->
            val on = isoDay in draft.activeDays
            view.isSelected = on
            view.setTextColor(if (on) selectedText else unselectedText)
        }
    }

    private fun updateScheduleSummary() {
        binding.tvSchedulePreset.text = SleepTimeFormatter.presetLabel(draft.activeDays)
        val bed = SleepTimeFormatter.formatMinutes(this, draft.bedtimeMinutes)
        val wake = SleepTimeFormatter.formatMinutes(this, draft.wakeMinutes)
        val dur = SleepTimeFormatter.formatDuration(draft.durationMinutes())
        binding.tvScheduleDuration.text = if (draft.isOvernight) {
            getString(R.string.sleep_overnight_summary_format, bed, wake, dur)
        } else {
            getString(R.string.sleep_same_day_summary_format, bed, wake, dur)
        }
    }

    private fun updateAllowedSummary() {
        binding.tvAlwaysAllowedSummary.text = if (draft.extraAllowedPackages.isEmpty()) {
            getString(R.string.sleep_always_allowed_default)
        } else {
            getString(R.string.sleep_always_allowed_plus_format, draft.extraAllowedPackages.size)
        }
    }

    private fun updateRowValues() {
        binding.tvBedtimeReminderValue.text = if (draft.bedtimeReminderMinBefore == 0) {
            getString(R.string.sleep_off)
        } else {
            getString(R.string.sleep_min_before_format, draft.bedtimeReminderMinBefore)
        }
        binding.tvMorningProtectionValue.text = if (draft.morningProtectionMin == 0) {
            getString(R.string.sleep_off)
        } else {
            getString(R.string.sleep_min_format, draft.morningProtectionMin)
        }
    }

    private fun showEndSleepConfirmationSheet(op: com.scrollguard.commitment.CommitmentOperation.ApplySleepSettings) {
        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(this, R.style.MinuteMine_BottomSheetDialog)
        val b = com.scrollguard.databinding.SheetSleepEndConfirmBinding.inflate(layoutInflater)
        sheet.setContentView(b.root)
        b.btnContinueSleeping.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            sheet.dismiss()
        }
        b.btnEndSleepVerify.setOnClickListener {
            sheet.dismiss()
            // Nothing is saved here: SleepSettingsGate applies exactly this OFF change only after
            // the ten questions and the final confirmation (hardening §7). Saving OFF first would
            // turn Sleep off from tomorrow even if the challenge were cancelled.
            sleepSettingsChallenge.launch(com.scrollguard.PinActivity.intentFor(this, op))
        }
        sheet.show()
    }

    private fun updateStatusBanner() {
        val a11yOk = com.scrollguard.AccessibilityUtils.isProtectionActive(this)
        val deferred = com.scrollguard.sleep.SleepModeController.hasDeferredChangesTonight()
        when {
            !a11yOk -> {
                binding.cardSleepStatusBanner.visibility = View.VISIBLE
                binding.tvSleepStatusBannerText.setText(R.string.sleep_status_perm_unavailable)
                binding.btnSleepStatusBannerAction.setText(R.string.sleep_status_fix_cta)
                binding.btnSleepStatusBannerAction.setOnClickListener {
                    startActivity(Intent(this, com.scrollguard.SetupGuideActivity::class.java))
                }
            }
            deferred -> {
                binding.cardSleepStatusBanner.visibility = View.VISIBLE
                binding.tvSleepStatusBannerText.setText(R.string.sleep_status_deferred_banner)
                binding.btnSleepStatusBannerAction.setText(R.string.sleep_status_verify_cta)
                binding.btnSleepStatusBannerAction.setOnClickListener {
                    applyTonightChallenge.launch(
                        com.scrollguard.PinActivity.intentFor(
                            this,
                            com.scrollguard.commitment.CommitmentOperation.ApplySleepChangeTonight
                        )
                    )
                }
            }
            else -> binding.cardSleepStatusBanner.visibility = View.GONE
        }
    }

    private fun updateLivePill() {
        val night = com.scrollguard.sleep.SleepModeController.currentNight()
        val now = System.currentTimeMillis()
        val phase = night?.phase(now) ?: com.scrollguard.engine.sleep.SleepPhase.OFF
        when (phase) {
            com.scrollguard.engine.sleep.SleepPhase.SLEEP -> {
                val endMin = com.scrollguard.sleep.SleepModeController.blockInfo()?.endsAtMinuteOfDay
                    ?: draft.wakeMinutes
                val end = SleepTimeFormatter.formatMinutes(this, endMin)
                binding.tvSleepLivePill.text = getString(R.string.sleep_active_until_format, end)
                binding.tvSleepLivePill.visibility = View.VISIBLE
            }
            com.scrollguard.engine.sleep.SleepPhase.MORNING -> {
                val end = SleepTimeFormatter.formatMinutes(this, draft.effectiveUnblockMinutes())
                binding.tvSleepLivePill.text = getString(R.string.sleep_morning_pill_format, end)
                binding.tvSleepLivePill.visibility = View.VISIBLE
            }
            com.scrollguard.engine.sleep.SleepPhase.OFF -> {
                binding.tvSleepLivePill.visibility = View.GONE
            }
        }
    }

    private fun setupBottomNav() {
        binding.bottomNav.selectedItemId = R.id.nav_sleep
        binding.bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_sleep -> true
                R.id.nav_home -> {
                    startActivity(
                        Intent(this, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    )
                    overridePendingTransition(0, 0)
                    finish()
                    true
                }
                R.id.nav_apps -> {
                    startActivity(
                        Intent(this, MainActivity::class.java)
                            .putExtra(MainActivity.EXTRA_OPEN_APPS_TAB, true)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    )
                    overridePendingTransition(0, 0)
                    finish()
                    true
                }
                R.id.nav_tasks -> {
                    TransitionUtil.startWithFade(this, Intent(this, TasksActivity::class.java))
                    false
                }
                R.id.nav_insights -> {
                    TransitionUtil.startWithFade(this, Intent(this, UsageStatsActivity::class.java))
                    false
                }
                else -> false
            }
        }
    }
}
