package com.scrollguard.commitment

import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.scrollguard.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Informed choice before the first committed rule, Sleep schedule or Focus session (owner's 1.0
 * brief §6): ordinary limits, the arithmetic challenge or the accessible mindful pause. Nothing is
 * pre-selected and nothing is saved on cancel, so nobody is enrolled silently.
 */
object CommitmentChoicePrompt {

    /** Pure: the order shown to the user. */
    val OPTIONS = listOf(CommitmentSettings.Mode.OFF, CommitmentSettings.Mode.ARITHMETIC, CommitmentSettings.Mode.ACCESSIBLE)

    /** Runs [onChosen] at once when a choice exists; otherwise asks first. Cancel = nothing happens. */
    fun ensure(activity: AppCompatActivity, onChosen: () -> Unit) {
        if (CommitmentSettings.hasExplicitChoice(activity)) { onChosen(); return }
        val labels = OPTIONS.map {
            activity.getString(when (it) {
                CommitmentSettings.Mode.OFF -> R.string.commitment_choice_off
                CommitmentSettings.Mode.ARITHMETIC -> R.string.commitment_choice_arithmetic
                CommitmentSettings.Mode.ACCESSIBLE -> R.string.commitment_choice_accessible
            })
        }.toTypedArray<CharSequence>()
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.commitment_choice_title)
            .setItems(labels) { _, which ->
                val mode = OPTIONS[which]
                activity.lifecycleScope.launch {
                    // From "no choice" (OFF) every target is allowed; setMode reads Room, so IO.
                    val saved = withContext(Dispatchers.IO) {
                        runCatching { CommitmentSettings.setMode(activity.applicationContext, mode) }.getOrNull()
                    } == CommitmentSettings.ChangeResult.Changed
                    if (saved && CommitmentSettings.hasExplicitChoice(activity)) onChosen()
                    else Snackbar.make(activity.findViewById(android.R.id.content),
                        R.string.commitment_choice_failed, Snackbar.LENGTH_LONG).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
