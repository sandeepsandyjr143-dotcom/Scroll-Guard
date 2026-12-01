package com.scrollguard.ui.rules

import android.app.usage.UsageStatsManager
import android.content.Context
import android.graphics.drawable.Drawable
import android.text.Editable
import android.text.TextWatcher
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.scrollguard.R
import com.scrollguard.apps.InstalledAppRepository
import com.scrollguard.databinding.ItemRuleAppPickBinding
import com.scrollguard.databinding.SheetRuleAppPickerBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Locale

/**
 * Searchable app chooser for per-app rules: icon, name, today's usage (when Usage Access is
 * granted), most-used first, and a badge on apps that already have a rule. App list comes from
 * InstalledAppRepository (the single source of truth for eligible apps); icons load lazily on IO.
 */
class RuleAppPickerSheet(
    private val context: Context,
    private val scope: LifecycleCoroutineScope,
    private val hasRule: (String) -> Boolean,
    private val onPicked: (packageName: String, label: String) -> Unit
) {
    data class Row(val packageName: String, val label: String, val usageMs: Long, val hasRule: Boolean)

    private val iconCache = LruCache<String, Drawable>(96)
    private var all: List<Row> = emptyList()

    fun show() {
        val dialog = BottomSheetDialog(context)
        val b = SheetRuleAppPickerBinding.inflate(LayoutInflater.from(context))
        dialog.setContentView(b.root)
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<FrameLayout>(com.google.android.material.R.id.design_bottom_sheet)
            if (sheet != null) {
                sheet.layoutParams.height = ViewGroup.LayoutParams.MATCH_PARENT
                BottomSheetBehavior.from(sheet).apply {
                    state = BottomSheetBehavior.STATE_EXPANDED
                    skipCollapsed = true
                }
            }
        }

        val adapter = Adapter { row ->
            dialog.dismiss()
            onPicked(row.packageName, row.label)
        }
        b.rvPickerApps.layoutManager = LinearLayoutManager(context)
        b.rvPickerApps.adapter = adapter

        fun applyFilter(q: String) {
            val query = q.trim().lowercase(Locale.getDefault())
            val rows = if (query.isEmpty()) all else all.filter {
                it.label.lowercase(Locale.getDefault()).contains(query)
            }
            adapter.submitList(rows)
            b.tvPickerEmpty.visibility = if (rows.isEmpty() && b.pbPickerLoading.visibility != View.VISIBLE) View.VISIBLE else View.GONE
        }
        b.etPickerSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = applyFilter(s?.toString().orEmpty())
        })

        dialog.show()
        scope.launch {
            all = withContext(Dispatchers.IO) { loadRows() }
            b.pbPickerLoading.visibility = View.GONE
            applyFilter(b.etPickerSearch.text?.toString().orEmpty())
        }
    }

    private suspend fun loadRows(): List<Row> {
        val apps = InstalledAppRepository.getEligibleApps(context)
        val usage = todayUsage()
        return apps.map { Row(it.packageName, it.label, usage[it.packageName] ?: 0L, hasRule(it.packageName)) }
            .sortedWith(
                compareByDescending<Row> { it.hasRule }
                    .thenByDescending { it.usageMs }
                    .thenBy { it.label.lowercase(Locale.getDefault()) }
            )
    }

    /** Today's foreground time per package; empty without Usage Access. */
    private fun todayUsage(): Map<String, Long> = try {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val start = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        usm.queryAndAggregateUsageStats(start, System.currentTimeMillis())
            .mapValues { it.value.totalTimeInForeground }
    } catch (e: Exception) {
        emptyMap()
    }

    private inner class Adapter(private val onClick: (Row) -> Unit) :
        ListAdapter<Row, Adapter.VH>(object : DiffUtil.ItemCallback<Row>() {
            override fun areItemsTheSame(a: Row, b: Row) = a.packageName == b.packageName
            override fun areContentsTheSame(a: Row, b: Row) = a == b
        }) {

        inner class VH(val b: ItemRuleAppPickBinding) : RecyclerView.ViewHolder(b.root) {
            var iconJob: Job? = null
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(ItemRuleAppPickBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(h: VH, position: Int) {
            val row = getItem(position)
            val ctx = h.b.root.context
            h.b.tvPickName.text = row.label
            h.b.ivPickIcon.contentDescription = row.label
            h.b.tvPickBadge.visibility = if (row.hasRule) View.VISIBLE else View.GONE
            val mins = row.usageMs / 60_000
            h.b.tvPickUsage.visibility = if (row.usageMs > 0) View.VISIBLE else View.GONE
            h.b.tvPickUsage.text = when {
                mins >= 60 -> ctx.getString(R.string.usage_today_hours_format, mins / 60, mins % 60)
                mins > 0 -> ctx.getString(R.string.usage_today_minutes_format, mins)
                else -> ctx.getString(R.string.usage_today_less_than_minute)
            }
            h.b.root.setOnClickListener { onClick(row) }

            h.iconJob?.cancel()
            val cached = iconCache.get(row.packageName)
            if (cached != null) {
                h.b.ivPickIcon.setImageDrawable(cached)
            } else {
                h.b.ivPickIcon.setImageResource(android.R.drawable.sym_def_app_icon)
                h.iconJob = scope.launch {
                    val icon = withContext(Dispatchers.IO) { InstalledAppRepository.loadIcon(ctx, row.packageName) }
                    if (icon != null) {
                        iconCache.put(row.packageName, icon)
                        if (h.bindingAdapterPosition != RecyclerView.NO_POSITION &&
                            getItem(h.bindingAdapterPosition).packageName == row.packageName
                        ) h.b.ivPickIcon.setImageDrawable(icon)
                    }
                }
            }
        }
    }
}
