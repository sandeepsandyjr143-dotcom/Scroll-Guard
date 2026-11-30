package com.scrollguard.ui.rules

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.scrollguard.R
import com.scrollguard.apps.InstalledAppRepository
import com.scrollguard.databinding.ItemAppStatusBinding
import com.scrollguard.engine.AppRuleStatus
import com.scrollguard.engine.BlockReason
import com.scrollguard.engine.PolicyDecision

fun BlockReason.toUserLabel(context: Context): String = when (this) {
    BlockReason.PARENT_IMMEDIATE -> context.getString(R.string.core_block_parent_immediate)
    BlockReason.PARENT_SCHEDULE -> context.getString(R.string.core_block_parent_schedule)
    BlockReason.PARENT_DAILY_LIMIT -> "Parent daily limit reached"
    BlockReason.PARENT_CYCLE_COOLDOWN -> context.getString(R.string.core_block_parent_cycle)
    BlockReason.PERSONAL_SCHEDULE -> context.getString(R.string.core_block_personal_schedule)
    BlockReason.PERSONAL_DAILY_LIMIT -> context.getString(R.string.core_block_personal_daily)
    BlockReason.PERSONAL_CYCLE_COOLDOWN -> context.getString(R.string.core_block_personal_cycle)
    BlockReason.FOCUS_TIMER -> "Focus session locked"
}

class AppStatusAdapter(
    private val onRowClicked: (AppRuleStatus) -> Unit
) : ListAdapter<AppRuleStatus, AppStatusAdapter.ViewHolder>(DiffCallback) {

    class ViewHolder(val binding: ItemAppStatusBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemAppStatusBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = getItem(position)
        val context = holder.binding.root.context

        with(holder.binding) {
            tvStatusAppName.text = item.appName
            tvStatusAppPackage.text = item.packageName

            val icon = InstalledAppRepository.loadIcon(context, item.packageName)
            if (icon != null) {
                ivStatusAppIcon.setImageDrawable(icon)
            } else {
                ivStatusAppIcon.setImageResource(android.R.drawable.sym_def_app_icon)
            }

            // Decision badge
            when (val decision = item.decision) {
                is PolicyDecision.Allowed -> {
                    tvDecisionBadge.text = "Allowed"
                    tvDecisionBadge.setTextColor(ContextCompat.getColor(context, R.color.sg_success))
                    tvBlockReason.visibility = View.GONE
                }
                is PolicyDecision.Blocked -> {
                    tvDecisionBadge.text = "Blocked"
                    tvDecisionBadge.setTextColor(ContextCompat.getColor(context, R.color.sg_error))
                    val reasonDesc = decision.reason.toUserLabel(context)
                    val unblockText = if (decision.unblockAtWallMs != null && decision.unblockAtWallMs > 0) {
                        val remainingSec = ((decision.unblockAtWallMs - System.currentTimeMillis()) / 1000).coerceAtLeast(0)
                        if (remainingSec > 60) {
                            "${remainingSec / 60}m ${remainingSec % 60}s"
                        } else {
                            "${remainingSec}s"
                        }
                    } else null

                    tvBlockReason.text = if (unblockText != null) {
                        "$reasonDesc (${context.getString(R.string.core_unblock_in_format, unblockText)})"
                    } else {
                        reasonDesc
                    }
                    tvBlockReason.visibility = View.VISIBLE
                }
            }

            // Cycle progress
            val activeCycle = item.cycles.firstOrNull()
            if (activeCycle != null) {
                val allowMin = activeCycle.allowanceMs / 60_000L
                val remMin = activeCycle.remainingMs / 60_000L
                val remSec = (activeCycle.remainingMs % 60_000L) / 1000L
                if (activeCycle.inCooldown) {
                    val coolEnds = activeCycle.cooldownEndsAtWallMs
                    val coolSec = if (coolEnds != null) {
                        ((coolEnds - System.currentTimeMillis()) / 1000L).coerceAtLeast(0)
                    } else 0L
                    tvCycleProgress.text = "Cooldown active: ${coolSec / 60}m ${coolSec % 60}s remaining"
                } else {
                    tvCycleProgress.text = "Cycle: ${remMin}m ${remSec}s remaining of ${allowMin}m"
                }
                tvCycleProgress.visibility = View.VISIBLE
            } else {
                tvCycleProgress.visibility = View.GONE
            }

            // Daily usage
            val dailyUsedMs = item.personalDailyUsedMs
            if (dailyUsedMs != null) {
                val usedMin = dailyUsedMs / 60_000L
                val usedSec = (dailyUsedMs % 60_000L) / 1000L
                tvDailyUsage.text = "Daily usage: ${usedMin}m ${usedSec}s today"
                tvDailyUsage.visibility = View.VISIBLE
            } else {
                tvDailyUsage.visibility = View.GONE
            }

            root.setOnClickListener {
                onRowClicked(item)
            }
        }
    }

    object DiffCallback : DiffUtil.ItemCallback<AppRuleStatus>() {
        override fun areItemsTheSame(oldItem: AppRuleStatus, newItem: AppRuleStatus): Boolean =
            oldItem.packageName == newItem.packageName

        override fun areContentsTheSame(oldItem: AppRuleStatus, newItem: AppRuleStatus): Boolean =
            oldItem == newItem
    }
}
