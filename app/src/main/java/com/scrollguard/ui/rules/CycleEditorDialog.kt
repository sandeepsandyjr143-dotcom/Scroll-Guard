package com.scrollguard.ui.rules

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.scrollguard.R
import com.scrollguard.databinding.DialogCycleEditorBinding

/**
 * Edits one repeating cycle: [allowedMin] minutes of actual use, then [cooldownMin] minutes of
 * break, repeating. Exact whole minutes 1..180, typed or ±1. Save is refused (with an inline
 * error) until both values are valid; nothing is applied to other apps.
 */
object CycleEditorDialog {

    fun show(
        context: Context, title: CharSequence, allowedMin: Int, cooldownMin: Int,
        onSave: (allowedMin: Int, cooldownMin: Int) -> Unit
    ) {
        val b = DialogCycleEditorBinding.inflate(LayoutInflater.from(context))
        b.etAllowed.setText(MinuteDuration.clamp(allowedMin).toString())
        b.etCooldown.setText(MinuteDuration.clamp(cooldownMin).toString())

        fun summary() {
            val a = MinuteDuration.parse(b.etAllowed.text?.toString())
            val c = MinuteDuration.parse(b.etCooldown.text?.toString())
            b.tvCycleSummary.text = if (a != null && c != null) cycleSummary(context, a, c)
            else context.getString(R.string.core_minutes_range_error, MinuteDuration.MIN, MinuteDuration.EDITOR_MAX)
        }
        fun step(et: EditText, delta: Int) {
            val cur = MinuteDuration.parse(et.text?.toString()) ?: if (delta > 0) MinuteDuration.MIN - 1 else MinuteDuration.MIN + 1
            val next = MinuteDuration.clamp(cur + delta)
            et.setText(next.toString()); et.setSelection(et.text.length)
            et.error = null
        }
        b.btnAllowedMinus.setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); step(b.etAllowed, -1) }
        b.btnAllowedPlus.setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); step(b.etAllowed, 1) }
        b.btnCooldownMinus.setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); step(b.etCooldown, -1) }
        b.btnCooldownPlus.setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); step(b.etCooldown, 1) }
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = summary()
        }
        b.etAllowed.addTextChangedListener(watcher)
        b.etCooldown.addTextChangedListener(watcher)
        summary()

        val dlg = MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(b.root)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { v ->
                val a = MinuteDuration.parse(b.etAllowed.text?.toString())
                val c = MinuteDuration.parse(b.etCooldown.text?.toString())
                val err = context.getString(R.string.core_minutes_range_error, MinuteDuration.MIN, MinuteDuration.EDITOR_MAX)
                b.etAllowed.error = if (a == null) err else null
                b.etCooldown.error = if (c == null) err else null
                if (a != null && c != null) {
                    v.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    dlg.dismiss()
                    onSave(a, c)
                }
            }
        }
        dlg.show()
    }

    /** "Use 10m → break 5m → repeat" — the compact repeat diagram in words. */
    fun cycleSummary(context: Context, allowedMin: Int, cooldownMin: Int): String =
        context.getString(R.string.cycle_summary_format, MinuteDuration.format(allowedMin), MinuteDuration.format(cooldownMin))
}
