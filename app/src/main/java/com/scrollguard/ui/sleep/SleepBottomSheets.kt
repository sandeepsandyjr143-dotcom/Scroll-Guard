package com.scrollguard.ui.sleep

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateFormat
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.RadioButton
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.scrollguard.R
import com.scrollguard.apps.InstalledAppRepository
import com.scrollguard.databinding.SheetSleepAllowedAppsBinding
import com.scrollguard.databinding.SheetSleepFreeTimeInfoBinding
import com.scrollguard.databinding.SheetSleepOptionsBinding
import com.scrollguard.databinding.SheetSleepTimePickerBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Polished Material 3 bottom sheets for Sleep Mode configuration.
 */
object SleepBottomSheets {

    fun showTimePicker(
        context: Context,
        title: String,
        initialMinutesOfDay: Int,
        durationProvider: (candidateMinutes: Int) -> Int,
        onConfirmed: (minutesOfDay: Int) -> Unit
    ) {
        val sheet = BottomSheetDialog(context, R.style.MinuteMine_BottomSheetDialog)
        val b = SheetSleepTimePickerBinding.inflate(LayoutInflater.from(context))
        sheet.setContentView(b.root)

        b.tvPickerTitle.text = title
        b.timePicker.setIs24HourView(DateFormat.is24HourFormat(context))
        b.timePicker.hour = (initialMinutesOfDay / 60).coerceIn(0, 23)
        b.timePicker.minute = (initialMinutesOfDay % 60).coerceIn(0, 59)

        fun updateDuration() {
            val mins = b.timePicker.hour * 60 + b.timePicker.minute
            val dur = durationProvider(mins)
            b.tvPickerDurationPreview.text =
                context.getString(R.string.sleep_duration_preview_format, SleepTimeFormatter.formatDuration(dur))
        }
        updateDuration()

        var lastHapticMs = 0L
        b.timePicker.setOnTimeChangedListener { view, _, _ ->
            updateDuration()
            val now = System.currentTimeMillis()
            if (now - lastHapticMs > 90L) {
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                lastHapticMs = now
            }
        }

        b.btnPickerCancel.setOnClickListener { sheet.dismiss() }
        b.btnPickerConfirm.setOnClickListener {
            val chosen = b.timePicker.hour * 60 + b.timePicker.minute
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            onConfirmed(chosen)
            sheet.dismiss()
        }
        sheet.show()
    }

    fun showFreeTimeInfo(context: Context, currentAllowanceMin: Int) {
        val sheet = BottomSheetDialog(context, R.style.MinuteMine_BottomSheetDialog)
        val b = SheetSleepFreeTimeInfoBinding.inflate(LayoutInflater.from(context))
        sheet.setContentView(b.root)

        val displayAllowance = currentAllowanceMin.coerceAtLeast(10)
        b.tvFreeTimeExplainBody.text = context.getString(
            R.string.sleep_free_time_how_body,
            displayAllowance,
            (displayAllowance - 2).coerceAtLeast(0)
        )
        b.segExample.setState(filled = 8, total = 10)
        b.btnInfoGotIt.setOnClickListener { sheet.dismiss() }
        sheet.show()
    }

    fun showBedtimeReminder(
        context: Context,
        currentMinBefore: Int,
        onSelected: (minBefore: Int) -> Unit
    ) {
        val options = listOf(0, 5, 10, 15, 30)
        showOptionSheet(
            context = context,
            title = context.getString(R.string.sleep_bedtime_reminder),
            subtitle = context.getString(R.string.sleep_bedtime_reminder_subtitle),
            showSunriseIcon = false,
            options = options.map { mins ->
                val label = if (mins == 0) context.getString(R.string.sleep_off)
                else context.getString(R.string.sleep_min_before_format, mins)
                mins to label
            },
            currentValue = currentMinBefore,
            previewFor = { mins ->
                if (mins == 0) context.getString(R.string.sleep_reminder_off_preview)
                else context.getString(R.string.sleep_reminder_on_preview, mins)
            },
            onConfirm = onSelected
        )
    }

    fun showMorningProtection(
        context: Context,
        currentMin: Int,
        wakeMinutes: Int,
        onSelected: (minutes: Int) -> Unit
    ) {
        val options = listOf(0, 5, 15, 30, 45, 60)
        showOptionSheet(
            context = context,
            title = context.getString(R.string.sleep_morning_protection),
            subtitle = context.getString(R.string.sleep_morning_protection_subtitle),
            showSunriseIcon = true,
            options = options.map { mins ->
                val label = if (mins == 0) context.getString(R.string.sleep_off)
                else context.getString(R.string.sleep_min_format, mins)
                mins to label
            },
            currentValue = currentMin,
            previewFor = { mins ->
                val readyAt = SleepTimeFormatter.formatMinutes(context, (wakeMinutes + mins) % 1440)
                if (mins == 0) context.getString(R.string.sleep_morning_off_preview, readyAt)
                else context.getString(R.string.sleep_morning_on_preview, readyAt)
            },
            onConfirm = onSelected
        )
    }

    private fun showOptionSheet(
        context: Context,
        title: String,
        subtitle: String,
        showSunriseIcon: Boolean,
        options: List<Pair<Int, String>>,
        currentValue: Int,
        previewFor: (Int) -> String,
        onConfirm: (Int) -> Unit
    ) {
        val sheet = BottomSheetDialog(context, R.style.MinuteMine_BottomSheetDialog)
        val b = SheetSleepOptionsBinding.inflate(LayoutInflater.from(context))
        sheet.setContentView(b.root)

        b.tvSheetTitle.text = title
        b.tvSheetSubtitle.text = subtitle
        b.ivSheetIcon.visibility = if (showSunriseIcon) View.VISIBLE else View.GONE

        var selected = currentValue
        val density = context.resources.displayMetrics.density
        val orangeTint = ContextCompat.getColorStateList(context, R.color.mm_orange)
        val textPrimary = ContextCompat.getColor(context, R.color.sg_text_primary)

        options.forEach { (value, label) ->
            val rb = RadioButton(context).apply {
                id = View.generateViewId()
                text = label
                textSize = 15f
                setTextColor(textPrimary)
                buttonTintList = orangeTint
                minHeight = (48 * density).toInt()
                isChecked = value == currentValue
                setOnClickListener {
                    selected = value
                    it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    b.tvSheetPreview.text = previewFor(selected)
                }
            }
            b.rgSheetOptions.addView(rb)
        }

        b.tvSheetPreview.text = previewFor(selected)
        b.btnSheetApply.setOnClickListener {
            onConfirm(selected)
            sheet.dismiss()
        }
        sheet.show()
    }

    fun showAlwaysAllowedApps(
        context: Context,
        scope: CoroutineScope,
        initialSelected: Set<String>,
        onConfirmed: (Set<String>) -> Unit
    ) {
        val sheet = BottomSheetDialog(context, R.style.MinuteMine_BottomSheetDialog)
        val b = SheetSleepAllowedAppsBinding.inflate(LayoutInflater.from(context))
        sheet.setContentView(b.root)

        val draft = initialSelected.toMutableSet()
        fun updateCount() {
            b.tvAllowedCount.text = if (draft.isEmpty()) "None added" else "${draft.size} selected"
        }
        updateCount()

        val allItems = mutableListOf<SimpleAppItem>()
        val filtered = mutableListOf<SimpleAppItem>()
        val adapter = AllowedAppAdapter(context, filtered, draft) { updateCount() }
        b.rvAllowedApps.layoutManager = LinearLayoutManager(context)
        b.rvAllowedApps.adapter = adapter

        fun applyFilter(query: String) {
            val q = query.trim().lowercase()
            filtered.clear()
            if (q.isEmpty()) filtered.addAll(allItems)
            else filtered.addAll(allItems.filter { it.label.lowercase().contains(q) })
            adapter.notifyDataSetChanged()
        }

        b.etSearchAllowed.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = applyFilter(s?.toString().orEmpty())
        })

        scope.launch(Dispatchers.IO) {
            val apps = InstalledAppRepository.getEligibleApps(context)
                .map { SimpleAppItem(it.packageName, it.label) }
                .sortedBy { it.label.lowercase() }
            withContext(Dispatchers.Main) {
                allItems.clear()
                allItems.addAll(apps)
                applyFilter(b.etSearchAllowed.text?.toString().orEmpty())
            }
        }

        b.btnAllowedCancel.setOnClickListener { sheet.dismiss() }
        b.btnAllowedSave.setOnClickListener {
            onConfirmed(draft.toSet())
            sheet.dismiss()
        }
        sheet.show()
    }

    private data class SimpleAppItem(val packageName: String, val label: String)

    private class AllowedAppAdapter(
        private val context: Context,
        private val items: List<SimpleAppItem>,
        private val selected: MutableSet<String>,
        private val onChanged: () -> Unit
    ) : RecyclerView.Adapter<AllowedAppAdapter.VH>() {

        class VH(val view: View, val icon: ImageView, val label: TextView, val check: CheckBox) :
            RecyclerView.ViewHolder(view)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val density = context.resources.displayMetrics.density
            val row = android.widget.LinearLayout(context).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                minimumHeight = (52 * density).toInt()
                setPadding((4 * density).toInt(), (6 * density).toInt(), (4 * density).toInt(), (6 * density).toInt())
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                isClickable = true
                isFocusable = true
            }
            val icon = ImageView(context).apply {
                layoutParams = android.widget.LinearLayout.LayoutParams((32 * density).toInt(), (32 * density).toInt())
            }
            val label = TextView(context).apply {
                textSize = 15f
                setTextColor(ContextCompat.getColor(context, R.color.sg_text_primary))
                layoutParams = android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = (12 * density).toInt()
                }
            }
            val check = CheckBox(context).apply {
                buttonTintList = ContextCompat.getColorStateList(context, R.color.mm_orange)
                isClickable = false
                isFocusable = false
            }
            row.addView(icon)
            row.addView(label)
            row.addView(check)
            return VH(row, icon, label, check)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.label.text = item.label
            holder.check.isChecked = item.packageName in selected
            val icon = InstalledAppRepository.loadIcon(context, item.packageName)
            if (icon != null) holder.icon.setImageDrawable(icon)
            else holder.icon.setImageResource(android.R.drawable.sym_def_app_icon)

            holder.view.setOnClickListener {
                if (!selected.add(item.packageName)) selected.remove(item.packageName)
                holder.check.isChecked = item.packageName in selected
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onChanged()
            }
        }
    }
}
