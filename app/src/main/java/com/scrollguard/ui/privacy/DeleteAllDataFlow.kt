package com.scrollguard.ui.privacy

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.scrollguard.R
import com.scrollguard.TimerState
import com.scrollguard.commitment.CommitmentSettings
import com.scrollguard.data.LocalDataEraser
import com.scrollguard.rules.AppRulesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings › Privacy Centre › Delete all app data (and Settings › Clear local data).
 *
 * While the user's own commitment verification protects a running focus session or personal
 * limits, the in-app shortcut is refused (it would remove those commitments without the
 * challenge). Android's own App info › Storage › Clear storage and Uninstall are never
 * obstructed: the refusal offers them directly.
 */
object DeleteAllDataFlow {

    fun start(activity: AppCompatActivity) {
        activity.lifecycleScope.launch {
            val guarded = CommitmentSettings.isEnabled(activity) && (TimerState.isRunning() ||
                withContext(Dispatchers.IO) { AppRulesRepository.hasPersonalRules(activity.applicationContext) })
            if (guarded) refuse(activity) else confirm(activity)
        }
    }

    private fun refuse(activity: AppCompatActivity) {
        AlertDialog.Builder(activity)
            .setTitle(R.string.delete_all_title)
            .setMessage(R.string.delete_all_refused_commitment)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.delete_all_open_android_settings) { _, _ ->
                runCatching {
                    activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:${activity.packageName}")))
                }
            }
            .show()
    }

    private fun confirm(activity: AppCompatActivity) {
        AlertDialog.Builder(activity)
            .setTitle(R.string.delete_all_title)
            .setMessage(R.string.delete_all_confirm)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.delete_all_confirm_button) { _, _ ->
                activity.lifecycleScope.launch {
                    val r = LocalDataEraser.erase(activity.applicationContext, LocalDataEraser.Scope.ALL)
                    if (r.ok) {
                        Toast.makeText(activity, R.string.delete_all_done, Toast.LENGTH_SHORT).show()
                        LocalDataEraser.restartClean(activity)
                    } else {
                        Toast.makeText(activity, R.string.core_delete_incomplete, Toast.LENGTH_LONG).show()
                    }
                }
            }
            .show()
    }
}
