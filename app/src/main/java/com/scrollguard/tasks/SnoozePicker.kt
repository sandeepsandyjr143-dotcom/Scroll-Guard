package com.scrollguard.tasks

import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog

/**
 * The one "Remind me later" chooser for every reminder surface (Tasks list, reminder screen):
 * presets plus a custom whole-minute value (1..1440, TaskLifecycle.snooze's range).
 */
object SnoozePicker {
    private val presets = intArrayOf(5, 10, 15, 30, 60)

    fun label(minutes: Int): String = when {
        minutes % 60 == 0 && minutes >= 60 -> if (minutes == 60) "1 hour" else "${minutes / 60} hours"
        minutes == 1 -> "1 minute"
        else -> "$minutes minutes"
    }

    fun show(context: Context, onChosen: (minutes: Int) -> Unit) {
        val labels = presets.map(::label) + "Custom…"
        AlertDialog.Builder(context)
            .setTitle("Remind me later")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which < presets.size) onChosen(presets[which]) else custom(context, onChosen)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun custom(context: Context, onChosen: (Int) -> Unit) {
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "1–1440 minutes"
        }
        val pad = (20 * context.resources.displayMetrics.density).toInt()
        val box = FrameLayout(context).apply { setPadding(pad, pad / 2, pad, 0); addView(input) }
        val dlg = AlertDialog.Builder(context)
            .setTitle("Snooze for how many minutes?")
            .setView(box)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val v = input.text?.toString()?.trim()?.toIntOrNull()
                if (v == null || v !in 1..1440) input.error = "Enter whole minutes from 1 to 1440"
                else { dlg.dismiss(); onChosen(v) }
            }
        }
        dlg.show()
    }
}
