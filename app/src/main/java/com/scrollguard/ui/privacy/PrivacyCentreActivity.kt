package com.scrollguard.ui.privacy

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.snackbar.Snackbar
import com.scrollguard.AccessibilityUtils
import com.scrollguard.R
import com.scrollguard.SetupGuideActivity
import com.scrollguard.applyEdgeToEdge
import com.scrollguard.data.ScrollGuardDatabase
import com.scrollguard.databinding.ActivityPrivacyCentreBinding
import com.scrollguard.ui.promise.PersonalPromiseStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Plain-language Privacy Centre showing verified local storage, live permission status,
 * and direct user controls over personal data.
 */
class PrivacyCentreActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPrivacyCentreBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPrivacyCentreBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdge(binding.root)

        binding.toolbar.setNavigationOnClickListener { finish() }

        binding.btnManagePermissions.setOnClickListener {
            startActivity(Intent(this, SetupGuideActivity::class.java))
        }

        binding.rowClearPromise.setOnClickListener {
            PersonalPromiseStore.clear(this)
            Snackbar.make(binding.root, R.string.privacy_promise_cleared, Snackbar.LENGTH_SHORT).show()
        }

        binding.rowOpenPolicy.setOnClickListener { openLink(R.string.ui_privacy_policy_url) }
        binding.rowOpenTerms.setOnClickListener { openLink(R.string.ui_terms_url) }
        binding.rowOpenSupport.setOnClickListener { openLink(R.string.ui_support_url) }
        binding.rowOpenDataDeletion.setOnClickListener { openLink(R.string.ui_data_deletion_url) }

        binding.rowDeleteAllData.setOnClickListener { DeleteAllDataFlow.start(this) }

        binding.rowClearHistory.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(R.string.privacy_clear_local_history)
                .setMessage(R.string.privacy_clear_history_confirm)
                .setPositiveButton(R.string.delete) { _, _ ->
                    lifecycleScope.launch {
                        val r = com.scrollguard.data.LocalDataEraser.erase(applicationContext,
                            com.scrollguard.data.LocalDataEraser.Scope.HISTORY)
                        Snackbar.make(binding.root,
                            if (r.ok) R.string.privacy_history_cleared else R.string.core_delete_incomplete,
                            Snackbar.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    override fun onResume() {
        super.onResume()
        val a11yState = when (AccessibilityUtils.getProtectionState(this)) {
            AccessibilityUtils.ProtectionState.ACTIVE -> "Protection ready (connected)"
            AccessibilityUtils.ProtectionState.ENABLED_BUT_NOT_RUNNING -> "Granted, service stopped (action required)"
            AccessibilityUtils.ProtectionState.DISABLED_MAY_BE_RESTRICTED -> "Off (may need Restricted Settings allowed)"
            AccessibilityUtils.ProtectionState.DISABLED -> "Off (action required)"
        }
        val usageOn = hasUsageAccess()
        val notifOn = androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()
        binding.tvPrivacyPermsStatus.text = buildString {
            append("• Accessibility: $a11yState\n")
            append("• Usage Access: ${if (usageOn) "Granted" else "Off"}\n")
            append("• Notifications: ${if (notifOn) "Granted" else "Off"}")
        }
    }

    private fun hasUsageAccess(): Boolean = runCatching {
        val appOps = getSystemService(android.app.AppOpsManager::class.java) ?: return false
        val mode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),
                packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),
                packageName
            )
        }
        mode == android.app.AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    /** Opens a public MinuteMine web page in the user's browser (the app itself makes no network request). */
    private fun openLink(urlRes: Int) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(getString(urlRes)))) }
            .onFailure { Toast.makeText(this, R.string.ui_privacy_no_browser, Toast.LENGTH_SHORT).show() }
    }
}
