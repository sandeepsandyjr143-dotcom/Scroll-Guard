package com.scrollguard.ui.sleep

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.scrollguard.MainActivity
import com.scrollguard.R
import com.scrollguard.TransitionUtil
import com.scrollguard.UsageStatsActivity
import com.scrollguard.applyEdgeToEdge
import com.scrollguard.databinding.ActivitySleepMorningReportBinding
import com.scrollguard.tasks.TasksActivity

/**
 * Good morning report screen matching Screen 3 of the approved visual benchmark.
 *
 * Strictly honest: never claims the user slept N hours and never fabricates 0% achievements
 * when no session record exists yet.
 */
class SleepMorningReportActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySleepMorningReportBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySleepMorningReportBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdge(binding.root)

        val cfg = SleepPreferencesStore.load(this)
        val report = SleepPreferencesStore.loadLastReport(this)

        val bedLabel = SleepTimeFormatter.formatMinutes(this, report.bedtimeMinutes)
        val wakeLabel = SleepTimeFormatter.formatMinutes(this, report.wakeMinutes)
        binding.tvReportWindow.text = "$bedLabel – $wakeLabel"
        binding.tvTonightTime.text = SleepTimeFormatter.formatMinutes(this, cfg.bedtimeMinutes)

        when (report.status) {
            MorningReportDataStatus.RECORDED, MorningReportDataStatus.PARTIAL_COVERAGE, MorningReportDataStatus.EARLY_EXIT -> {
                val pct = report.usedPercent
                binding.tvReportPercent.text = "$pct%"
                binding.tvReportUsedValue.text = getString(R.string.sleep_min_format, report.usedMinutes)
                binding.tvReportUsedLabel.text = getString(R.string.sleep_report_used)
                binding.tvReportAllowance.text = getString(R.string.sleep_min_format, report.allowanceMinutes)
                binding.tvReportUnused.text = getString(R.string.sleep_min_format, report.unusedMinutes)
                binding.ringMorningUsage.setProgressFraction(pct / 100f, animate = true)
                binding.tvReportSummary.text = when (report.status) {
                    MorningReportDataStatus.PARTIAL_COVERAGE ->
                        getString(R.string.sleep_report_partial_format, report.usedMinutes, report.allowanceMinutes)
                    MorningReportDataStatus.EARLY_EXIT ->
                        getString(R.string.sleep_report_early_exit_format, report.usedMinutes, report.allowanceMinutes)
                    else ->
                        getString(R.string.sleep_report_recorded_format, report.usedMinutes, report.allowanceMinutes)
                }
                binding.rowReportStats.visibility = View.VISIBLE
            }
            MorningReportDataStatus.ZERO_ALLOWANCE -> {
                binding.tvReportPercent.text = "—"
                binding.tvReportUsedValue.text = getString(R.string.sleep_min_format, 0)
                binding.tvReportUsedLabel.text = getString(R.string.sleep_report_allowance_zero_label)
                binding.rowReportStats.visibility = View.GONE
                binding.ringMorningUsage.setProgressFraction(0f, animate = false)
                binding.tvReportSummary.text = getString(R.string.sleep_report_zero_allowance)
            }
            MorningReportDataStatus.SCHEDULE_DISABLED -> {
                binding.tvReportPercent.text = "—"
                binding.tvReportUsedValue.text = "Off"
                binding.tvReportUsedLabel.text = getString(R.string.sleep_mode_title)
                binding.rowReportStats.visibility = View.GONE
                binding.ringMorningUsage.setProgressFraction(0f, animate = false)
                binding.tvReportSummary.text = getString(R.string.sleep_report_disabled)
            }
            MorningReportDataStatus.NO_DATA -> {
                binding.tvReportPercent.text = "—"
                binding.tvReportUsedValue.text = "—"
                binding.tvReportUsedLabel.text = getString(R.string.sleep_report_awaiting)
                binding.tvReportAllowance.text = getString(R.string.sleep_min_format, cfg.freeTimeAllowanceMin)
                binding.tvReportUnused.text = "—"
                binding.rowReportStats.visibility = View.VISIBLE
                binding.ringMorningUsage.setProgressFraction(0f, animate = false)
                binding.tvReportSummary.text = getString(R.string.sleep_report_no_data)
            }
        }

        binding.cardTonight.setOnClickListener {
            finish()
        }
        binding.btnReportDone.setOnClickListener { finish() }

        val hasRecordedNight = report.status == MorningReportDataStatus.RECORDED ||
            report.status == MorningReportDataStatus.PARTIAL_COVERAGE ||
            report.status == MorningReportDataStatus.EARLY_EXIT ||
            report.status == MorningReportDataStatus.ZERO_ALLOWANCE
        if (hasRecordedNight && report.recordedAtWallMs > 0L) {
            binding.tvReportAttempts.visibility = View.VISIBLE
            binding.tvReportAttempts.text = when (report.reopenAttempts) {
                0 -> getString(R.string.sleep_report_attempts_zero)
                1 -> getString(R.string.sleep_report_attempts_one)
                else -> getString(R.string.sleep_report_attempts_format, report.reopenAttempts)
            }
        } else {
            binding.tvReportAttempts.visibility = View.GONE
        }

        binding.bottomNav.selectedItemId = R.id.nav_sleep
        binding.bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_sleep -> { finish(); true }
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
                R.id.nav_tasks -> { TransitionUtil.startWithFade(this, Intent(this, TasksActivity::class.java)); false }
                R.id.nav_insights -> { TransitionUtil.startWithFade(this, Intent(this, UsageStatsActivity::class.java)); false }
                else -> false
            }
        }
    }
}
