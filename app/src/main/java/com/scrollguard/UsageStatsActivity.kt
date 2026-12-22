package com.scrollguard

import android.os.Bundle
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.github.mikephil.charting.components.XAxis
import com.github.mikephil.charting.data.BarData
import com.github.mikephil.charting.data.BarDataSet
import com.github.mikephil.charting.data.BarEntry
import com.github.mikephil.charting.formatter.ValueFormatter
import com.google.android.material.snackbar.Snackbar
import com.scrollguard.data.DataRepository
import com.scrollguard.databinding.ActivityUsageStatsBinding
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class UsageStatsActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "UsageStatsActivity"
    }

    private lateinit var binding: ActivityUsageStatsBinding
    private lateinit var repository: DataRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityUsageStatsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdge(binding.root)

        repository = DataRepository.getInstance(this)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { TransitionUtil.finishWithFade(this) }

        // Set before the async load below so there's never a frame showing raw "0h 0m"/"0"
        // hardcoded text — the real data comes from a Room Flow that hasn't emitted yet.
        binding.tvTotalSaved.text = getString(R.string.time_saved_format, 0, 0)
        binding.tvTotalCycles.text = "0"

        setupChart()
        loadStats()
    }

    override fun onResume() {
        super.onResume()
        loadAppUsage() // refreshed on return (e.g. after granting Usage Access)
    }

    /** Real per-app foreground time for apps with any limit; no chart is invented. */
    private fun loadAppUsage() {
        lifecycleScope.launch {
            val box = binding.layoutAppUsage
            val state = binding.tvAppUsageState
            box.removeAllViews(); box.addView(state)
            state.setText(R.string.insights_loading)
            val (labels, windows) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val dao = com.scrollguard.data.ScrollGuardDatabase.getDatabase(applicationContext).ruleDao()
                val pkgs = com.scrollguard.engine.RuleSource.values()
                    .flatMap { dao.packagesFor(it.name) }.toSet()
                val names = pkgs.associateWith { pkg ->
                    dao.getRulesFor(pkg).firstOrNull()?.appName?.takeIf { it.isNotBlank() } ?: pkg
                }
                names to com.scrollguard.ui.home.HomeSummary.appUsageWindows(applicationContext, pkgs)
            }
            when {
                labels.isEmpty() -> { state.setText(R.string.insights_no_rules); return@launch }
                windows == null -> { state.setText(R.string.insights_no_access); return@launch }
            }
            val (today, week, month) = windows!!
            state.setText(R.string.insights_columns)
            val d = resources.displayMetrics.density
            labels.entries.sortedByDescending { week[it.key] ?: 0L }.forEach { (pkg, name) ->
                val t = fmtMs(today[pkg] ?: 0L); val w = fmtMs(week[pkg] ?: 0L); val m = fmtMs(month[pkg] ?: 0L)
                val row = android.widget.LinearLayout(this@UsageStatsActivity).apply {
                    orientation = android.widget.LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    minimumHeight = (48 * d).toInt()
                    setPadding(0, (8 * d).toInt(), 0, 0)
                    contentDescription = getString(R.string.insights_app_row_cd, name, t, w, m)
                    importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
                }
                row.addView(android.widget.ImageView(this@UsageStatsActivity).apply {
                    setImageDrawable(com.scrollguard.apps.InstalledAppRepository.loadIcon(this@UsageStatsActivity, pkg))
                    layoutParams = android.widget.LinearLayout.LayoutParams((36 * d).toInt(), (36 * d).toInt())
                        .apply { marginEnd = (12 * d).toInt() }
                    importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
                row.addView(android.widget.TextView(this@UsageStatsActivity).apply {
                    text = name
                    setTextColor(ContextCompat.getColor(this@UsageStatsActivity, R.color.text_primary))
                    textSize = 15f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    layoutParams = android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
                row.addView(android.widget.TextView(this@UsageStatsActivity).apply {
                    text = "$t · $w · $m"
                    setTextColor(ContextCompat.getColor(this@UsageStatsActivity, R.color.text_secondary))
                    textSize = 14f
                    importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
                box.addView(row)
            }
            box.addView(android.widget.TextView(this@UsageStatsActivity).apply {
                setText(R.string.insights_source_note)
                setTextColor(ContextCompat.getColor(this@UsageStatsActivity, R.color.text_muted))
                textSize = 12f
                setPadding(0, (12 * d).toInt(), 0, 0)
            })
        }
    }

    private fun fmtMs(ms: Long): String {
        val min = ms / 60_000L
        return if (min >= 60) "${min / 60}h ${min % 60}m" else "${min}m"
    }

    private fun setupChart() {
        binding.chart.apply {
            description.isEnabled = false
            setDrawGridBackground(false)
            setDrawBarShadow(false)
            legend.isEnabled = false
            setNoDataText(getString(R.string.no_data_yet))
            setNoDataTextColor(ContextCompat.getColor(this@UsageStatsActivity, R.color.text_secondary))

            xAxis.apply {
                position = XAxis.XAxisPosition.BOTTOM
                textColor = ContextCompat.getColor(this@UsageStatsActivity, R.color.text_secondary)
                setDrawGridLines(false)
                granularity = 1f
                // FIX M7: Initial formatter is a no-op. The real formatter
                // is set in loadStats() once we have actual records.
                valueFormatter = object : ValueFormatter() {
                    override fun getFormattedValue(value: Float): String = ""
                }
            }

            axisLeft.apply {
                textColor = ContextCompat.getColor(this@UsageStatsActivity, R.color.text_secondary)
                setDrawGridLines(true)
                gridColor = ContextCompat.getColor(this@UsageStatsActivity, R.color.bg_surface_intense)
                axisMinimum = 0f
            }
            axisRight.isEnabled = false
        }
    }

    private fun loadStats() {
        lifecycleScope.launch {
            try {
                val records = repository.recentUsage.first().reversed()

                // Real measurements only (AnalyticsCalculator): the old score showed 70 % with no
                // data and 70 + 4 × cycles otherwise, regardless of what actually happened.
                val summary = com.scrollguard.analytics.AnalyticsCalculator.summarize(
                    records.map { com.scrollguard.analytics.AnalyticsCalculator.DayRecord(it.date, it.secondsSaved, it.cyclesCompleted) },
                    java.time.LocalDate.now(), 7, java.time.ZoneId.systemDefault()
                )
                val totalSecs = summary.lockedSeconds
                val h = totalSecs / 3600
                val m = (totalSecs % 3600) / 60
                binding.tvTotalSaved.text = getString(R.string.time_saved_format, h, m)
                binding.tvTotalCycles.text = summary.cyclesCompleted.toString()
                binding.tvDisciplineScore.text = summary.consistencyPercent?.let { "$it%" } ?: getString(R.string.core_no_data_dash)

                if (records.isEmpty()) {
                    binding.chart.visibility = android.view.View.GONE
                    binding.layoutEmptyState.visibility = android.view.View.VISIBLE
                } else {
                    binding.chart.visibility = android.view.View.VISIBLE
                    binding.layoutEmptyState.visibility = android.view.View.GONE

                    val entries = records.mapIndexed { index, record ->
                        BarEntry(index.toFloat(), record.secondsSaved / 60f)
                    }

                    val dataSet = BarDataSet(entries, getString(R.string.chart_minutes_saved_label)).apply {
                        color = ContextCompat.getColor(this@UsageStatsActivity, R.color.primary)
                        setDrawValues(true)
                        valueTextColor = ContextCompat.getColor(this@UsageStatsActivity, R.color.text_secondary)
                        valueTextSize = 10f
                        highLightAlpha = 0
                    }

                    binding.chart.data = BarData(dataSet)
                    binding.chart.xAxis.valueFormatter = object : ValueFormatter() {
                        override fun getFormattedValue(value: Float): String {
                            val index = value.toInt()
                            if (index < 0 || index >= records.size) return ""
                            val sdf = SimpleDateFormat("MM/dd", Locale.getDefault())
                            return sdf.format(Date(records[index].date))
                        }
                    }

                    // MPAndroidChart otherwise sizes the X-axis range tightly around however
                    // many entries exist, which visibly shoves a single bar (a new user's very
                    // first day of data) hard against one edge instead of centering it — fitBars
                    // pads the axis range by half a bar-width on each side regardless of count.
                    binding.chart.setFitBars(true)

                    binding.chart.animateY(1000)
                    binding.chart.invalidate()
                }

                // Load and render top blocked apps
                loadTopBlockedApps()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load usage stats", e)
                Snackbar.make(binding.root, getString(R.string.error_loading_stats), Snackbar.LENGTH_LONG)
                    .setAction(getString(R.string.action_retry)) { loadStats() }
                    .show()
            }
        }
    }

    private fun loadTopBlockedApps() {
        lifecycleScope.launch {
            try {
                repository.getTopBlockedApps().collect { topApps ->
                    binding.layoutTopBlockedApps.removeAllViews()

                    if (topApps.isEmpty()) {
                        binding.layoutTopBlockedApps.addView(binding.tvNoBlocks)
                        binding.tvNoBlocks.visibility = android.view.View.VISIBLE
                    } else {
                        for (i in topApps.indices) {
                            val item = topApps[i]
                            val rank = "#${i + 1}"

                            val rowView = android.widget.LinearLayout(this@UsageStatsActivity).apply {
                                orientation = android.widget.LinearLayout.HORIZONTAL
                                layoutParams = android.widget.LinearLayout.LayoutParams(
                                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                                ).apply {
                                    if (i > 0) topMargin = (12 * resources.displayMetrics.density).toInt()
                                }
                                gravity = android.view.Gravity.CENTER_VERTICAL
                            }

                            val iconSize = (28 * resources.displayMetrics.density).toInt()
                            val iconMargin = (10 * resources.displayMetrics.density).toInt()
                            val ivIcon = android.widget.ImageView(this@UsageStatsActivity).apply {
                                val d = com.scrollguard.apps.InstalledAppRepository.loadIcon(this@UsageStatsActivity, item.packageName)
                                if (d != null) setImageDrawable(d) else setImageResource(android.R.drawable.sym_def_app_icon)
                                contentDescription = item.appName
                                layoutParams = android.widget.LinearLayout.LayoutParams(iconSize, iconSize).apply {
                                    marginEnd = iconMargin
                                }
                            }

                            val tvName = android.widget.TextView(this@UsageStatsActivity).apply {
                                text = "$rank  ${item.appName}"
                                setTextColor(ContextCompat.getColor(this@UsageStatsActivity, R.color.text_primary))
                                textSize = 15f
                                setTypeface(null, android.graphics.Typeface.BOLD)
                                layoutParams = android.widget.LinearLayout.LayoutParams(
                                    0,
                                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                                    1f
                                )
                            }

                            val tvCount = android.widget.TextView(this@UsageStatsActivity).apply {
                                text = getString(R.string.times_blocked_format, item.count)
                                setTextColor(ContextCompat.getColor(this@UsageStatsActivity, R.color.text_secondary))
                                textSize = 13f
                            }

                            rowView.addView(ivIcon)
                            rowView.addView(tvName)
                            rowView.addView(tvCount)
                            binding.layoutTopBlockedApps.addView(rowView)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load top blocked apps", e)
            }
        }
    }
}
