package com.scrollguard.parental

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.scrollguard.R
import com.scrollguard.data.parental.ParentalAppRestriction
import com.scrollguard.databinding.ItemParentalAppBinding

class ParentalAppAdapter(
    private var items: List<ParentalAppRestriction>,
    private val onAllowanceChanged: (ParentalAppRestriction, Int) -> Unit,
    private val onEnabledChanged: (ParentalAppRestriction, Boolean) -> Unit,
    private val onDeleteClicked: (ParentalAppRestriction) -> Unit,
    /** Opens the full rule editor (cycle / daily / always blocked) for this app. */
    private val onConfigureClicked: ((ParentalAppRestriction) -> Unit)? = null
) : RecyclerView.Adapter<ParentalAppAdapter.ViewHolder>() {

    /** Family whose child-device icons to show (AppIconLoader). */
    var familyId: String? = null

    class ViewHolder(val binding: ItemParentalAppBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemParentalAppBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        // `var`, not `val`: reassigned on every optimistic tap below so a run of rapid taps on
        // the same bound view stacks correctly from the last-displayed value instead of each
        // tap recomputing from the same stale bind-time value (which used to make N rapid taps
        // net one effective increment instead of N, since every write raced from the same base).
        var item = items[position]
        with(holder.binding) {
            fun renderAllowance(current: ParentalAppRestriction) {
                val ctx = root.context
                val allowanceMin = current.allowanceSeconds / 60
                tvAllowanceValue.text = "${allowanceMin}m"
                // DEC22 P0 §1: show what the child actually enforces. A "blocked now" pause and a
                // disabled daily cap used to be hidden behind "Xm remaining".
                val day = current.consumedEpochDay
                val limit = current.allowanceSeconds.toLong() +
                    if (day != 0L && current.bonusEpochDay == day) current.bonusSeconds else 0
                val remaining = (limit - current.consumedSeconds).coerceAtLeast(0)
                when {
                    current.packageName in pausedPackages -> {
                        tvAllowanceSubtitle.text = ctx.getString(R.string.parent_app_paused)
                        progressRemaining.progress = 0
                    }
                    !current.dailyLimitEnabled -> {
                        tvAllowanceSubtitle.text = ctx.getString(R.string.parent_app_no_cap)
                        progressRemaining.progress = 100
                    }
                    else -> {
                        tvAllowanceSubtitle.text = ctx.getString(R.string.parent_app_remaining_format,
                            remaining / 60, limit / 60)
                        progressRemaining.progress = if (limit > 0)
                            ((remaining * 100) / limit).toInt().coerceIn(0, 100) else 0
                    }
                }
            }

            com.scrollguard.icons.AppIconLoader.bind(ivAppIcon, tvMonogram, familyId, item.packageName, item.appName)
            tvAppName.text = item.appName
            renderAllowance(item)

            // Switch (detach listener first to avoid re-triggering during bind)
            switchEnabled.setOnCheckedChangeListener(null)
            switchEnabled.isChecked = item.enabled
            switchEnabled.contentDescription = switchEnabled.context.getString(
                R.string.cd_restrict_app_format, item.appName
            )
            switchEnabled.setOnCheckedChangeListener { _, isChecked ->
                item = item.copy(enabled = isChecked)
                onEnabledChanged(item, isChecked)
            }

            // Steppers — update the local item and re-render immediately (optimistic UI);
            // onAllowanceChanged carries the already-stacked value to the caller, which
            // debounces the actual network write.
            btnMinus.setOnClickListener {
                // Setting a daily total ends a "blocked now" pause and turns the cap on (the write
                // does the same: SyncEngine.writeAppRestriction(setsDailyCap = true)).
                pausedPackages = pausedPackages - item.packageName
                item = item.copy(allowanceSeconds = (item.allowanceSeconds - (5 * 60)).coerceAtLeast(0), dailyLimitEnabled = true)
                renderAllowance(item)
                onAllowanceChanged(item, item.allowanceSeconds)
            }

            btnPlus.setOnClickListener {
                pausedPackages = pausedPackages - item.packageName
                item = item.copy(allowanceSeconds = (item.allowanceSeconds + (5 * 60)).coerceAtMost(24 * 3600), dailyLimitEnabled = true)
                renderAllowance(item)
                onAllowanceChanged(item, item.allowanceSeconds)
            }

            btnDelete.setOnClickListener {
                onDeleteClicked(item)
            }

            root.setOnClickListener { onConfigureClicked?.invoke(item) }
            root.contentDescription = root.context.getString(R.string.ui_configure_rules)
        }
    }

    /** Packages under an indefinite parent pause ("blocked now"). */
    var pausedPackages: Set<String> = emptySet()

    override fun getItemCount(): Int = items.size

    fun submitList(newList: List<ParentalAppRestriction>) {
        items = newList
        notifyDataSetChanged()
    }
}
