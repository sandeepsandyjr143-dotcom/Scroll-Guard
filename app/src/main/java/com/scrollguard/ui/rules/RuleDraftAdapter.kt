package com.scrollguard.ui.rules

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.scrollguard.R
import com.scrollguard.apps.InstalledAppRepository
import com.scrollguard.databinding.ItemRuleDraftBinding

/** A newly selected app's limit, not saved until the whole review is confirmed. */
data class RuleDraft(
    val packageName: String,
    val label: String,
    val allowedMin: Int,
    val cooldownMin: Int,
    /** True once the user set or confirmed this app's values (or chose "same for all"). */
    val reviewed: Boolean
)

class RuleDraftAdapter(private val onClick: (Int) -> Unit) : RecyclerView.Adapter<RuleDraftAdapter.VH>() {

    var items: List<RuleDraft> = emptyList()
        set(value) { field = value; notifyDataSetChanged() }

    class VH(val b: ItemRuleDraftBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(ItemRuleDraftBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun getItemCount() = items.size

    override fun onBindViewHolder(h: VH, position: Int) {
        val d = items[position]
        val ctx = h.b.root.context
        h.b.ivDraftIcon.setImageDrawable(InstalledAppRepository.loadIcon(ctx, d.packageName))
        h.b.tvDraftName.text = d.label
        val cycle = CycleEditorDialog.cycleSummary(ctx, d.allowedMin, d.cooldownMin)
        h.b.tvDraftCycle.text = cycle
        h.b.tvDraftStatus.setText(if (d.reviewed) R.string.picker_review_ready else R.string.picker_review_needed)
        h.b.tvDraftStatus.setTextColor(ContextCompat.getColor(ctx, if (d.reviewed) R.color.sg_text_secondary else R.color.mm_orange_dark))
        h.b.cardDraft.contentDescription = ctx.getString(R.string.picker_review_row_cd, d.label, cycle,
            ctx.getString(if (d.reviewed) R.string.picker_review_ready else R.string.picker_review_needed))
        h.b.cardDraft.setOnClickListener { onClick(h.bindingAdapterPosition) }
    }
}
