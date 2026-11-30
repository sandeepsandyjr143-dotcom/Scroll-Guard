package com.scrollguard.parental

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.scrollguard.R
import com.scrollguard.data.parental.ParentalAppRestriction
import com.scrollguard.databinding.ItemChildAppStatusBinding

/**
 * Child application dashboard adapter displaying live monitored apps,
 * usage progress, cooldown state, and synchronization health.
 */
class ChildAppStatusAdapter(
    private var items: List<ParentalAppRestriction> = emptyList()
) : RecyclerView.Adapter<ChildAppStatusAdapter.ViewHolder>() {

    class ViewHolder(val binding: ItemChildAppStatusBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemChildAppStatusBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        with(holder.binding) {
            val context = root.context
            tvChildMonogram.text = item.appName.firstOrNull()?.uppercase() ?: "A"
            tvChildAppName.text = item.appName

            val totalMin = item.allowanceSeconds / 60
            val remainingMin = (item.remainingSeconds / 60).coerceAtLeast(0)
            val usedMin = (totalMin - remainingMin).coerceAtLeast(0)

            val usedProgress = if (item.allowanceSeconds > 0) {
                ((usedMin.toFloat() / totalMin.toFloat()) * 100).toInt().coerceIn(0, 100)
            } else {
                100
            }
            progressChildUsage.progress = usedProgress

            tvChildUsageText.text = context.getString(
                R.string.child_usage_summary_format, usedMin, totalMin
            )

            if (!item.enabled) {
                tvChildStatusBadge.text = context.getString(R.string.status_inactive)
                tvChildStatusBadge.setBackgroundResource(R.drawable.bg_pill_neutral)
                tvChildStatusBadge.setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                tvChildCooldownInfo.text = context.getString(R.string.child_restriction_off)
            } else if (remainingMin > 0) {
                tvChildStatusBadge.text = context.getString(R.string.status_available)
                tvChildStatusBadge.setBackgroundResource(R.drawable.bg_pill_success)
                tvChildStatusBadge.setTextColor(ContextCompat.getColor(context, R.color.success))
                tvChildCooldownInfo.text = context.getString(R.string.child_remaining_window_format, remainingMin)
            } else {
                tvChildStatusBadge.text = context.getString(R.string.status_in_cooldown)
                tvChildStatusBadge.setBackgroundResource(R.drawable.bg_pill_soft_orange)
                tvChildStatusBadge.setTextColor(ContextCompat.getColor(context, R.color.dark_orange))
                tvChildCooldownInfo.text = context.getString(R.string.child_in_break)
            }

            tvChildLastSync.text = context.getString(R.string.synced_active)
        }
    }

    override fun getItemCount(): Int = items.size

    fun submitList(newList: List<ParentalAppRestriction>) {
        items = newList
        notifyDataSetChanged()
    }
}
