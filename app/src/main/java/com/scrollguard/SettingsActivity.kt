package com.scrollguard

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.scrollguard.data.ScrollGuardDatabase
import com.scrollguard.databinding.ActivitySettingsBinding
import com.scrollguard.rules.AppRulesRepository
import com.scrollguard.rules.EnforcementLevel
import com.scrollguard.ui.theme.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding

    private val motivationPrefs by lazy {
        getSharedPreferences("minutemine_motivation_prefs", MODE_PRIVATE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdge(binding.root)

        binding.toolbar.setNavigationOnClickListener { finish() }

        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "1.0"
        binding.tvAboutVersion.text = getString(R.string.ui_version_format, version)

        setupAppearance()
        setupMotivation()
        setupHealthAndPrivacy()
    }

    override fun onResume() {
        super.onResume()
        AppRulesRepository.refreshHealth(this)
        val health = AppRulesRepository.health.value
        binding.tvHealthSummary.text = when (health.level) {
            EnforcementLevel.ACTIVE -> getString(R.string.protection_active)
            EnforcementLevel.DEGRADED -> getString(R.string.protection_degraded)
            EnforcementLevel.INACTIVE -> getString(R.string.protection_setup_required)
            EnforcementLevel.INITIALIZING -> getString(R.string.core_protection_initializing)
            EnforcementLevel.RECOVERY_REQUIRED -> getString(R.string.core_protection_recovery)
        }
    }

    private fun setupAppearance() {
        updateThemeLabel()
        binding.rowTheme.setOnClickListener {
            val modes = arrayOf(
                ThemeManager.ThemeMode.SYSTEM,
                ThemeManager.ThemeMode.LIGHT,
                ThemeManager.ThemeMode.DARK
            )
            val labels = arrayOf(
                getString(R.string.theme_system),
                getString(R.string.theme_light),
                getString(R.string.theme_dark)
            )
            val currentIdx = modes.indexOf(ThemeManager.getSavedMode(this)).coerceAtLeast(0)
            AlertDialog.Builder(this)
                .setTitle(R.string.settings_theme_label)
                .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                    ThemeManager.setMode(this, modes[which])
                    updateThemeLabel()
                    dialog.dismiss()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun updateThemeLabel() {
        binding.tvCurrentTheme.text = when (ThemeManager.getSavedMode(this)) {
            ThemeManager.ThemeMode.SYSTEM -> getString(R.string.theme_system)
            ThemeManager.ThemeMode.LIGHT -> getString(R.string.theme_light)
            ThemeManager.ThemeMode.DARK -> getString(R.string.theme_dark)
        }
    }

    private fun setupMotivation() {
        val enabled = motivationPrefs.getBoolean("motivation_enabled", true)
        binding.switchMotivation.isChecked = enabled
        binding.rowMotivationCategory.isEnabled = enabled
        binding.tvMotivationCategory.text = motivationPrefs.getString("motivation_category", "Growth")

        binding.switchMotivation.setOnCheckedChangeListener { _, isChecked ->
            motivationPrefs.edit().putBoolean("motivation_enabled", isChecked).apply()
            binding.rowMotivationCategory.isEnabled = isChecked
        }

        binding.rowMotivationCategory.setOnClickListener {
            val categories = arrayOf(
                "Growth", "Study", "Career", "Entrepreneurship", "Discipline", "Calm", "General wellbeing"
            )
            val current = motivationPrefs.getString("motivation_category", "Growth")
            val currentIdx = categories.indexOf(current).coerceAtLeast(0)
            AlertDialog.Builder(this)
                .setTitle(R.string.settings_motivation_category)
                .setSingleChoiceItems(categories, currentIdx) { dialog, which ->
                    motivationPrefs.edit().putString("motivation_category", categories[which]).apply()
                    binding.tvMotivationCategory.text = categories[which]
                    dialog.dismiss()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun setupHealthAndPrivacy() {
        binding.rowProtectionHealth.setOnClickListener {
            startActivity(Intent(this, SetupGuideActivity::class.java))
        }

        binding.rowPrivacyData.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(R.string.ui_privacy_dialog_title)
                .setMessage(R.string.ui_privacy_dialog_body)
                .setPositiveButton(R.string.ui_privacy_read_full) { _, _ ->
                    runCatching {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.ui_privacy_policy_url))))
                    }.onFailure { Toast.makeText(this, R.string.ui_privacy_no_browser, Toast.LENGTH_SHORT).show() }
                }
                .setNegativeButton(R.string.ui_close, null)
                .show()
        }

        binding.rowClearLocalData.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(R.string.settings_clear_local_data)
                .setMessage(R.string.settings_clear_local_confirm)
                .setPositiveButton(R.string.delete) { _, _ ->
                    lifecycleScope.launch(Dispatchers.IO) {
                        val db = ScrollGuardDatabase.getDatabase(applicationContext)
                        db.clearAllTables()
                        TimerState.reset(applicationContext)
                        withContext(Dispatchers.Main) {
                            Toast.makeText(this@SettingsActivity, R.string.settings_local_data_cleared, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        binding.rowAbout.setOnClickListener {
            AlertDialog.Builder(this)
                .setIcon(R.drawable.ic_minutemine_mark)
                .setTitle(R.string.app_name)
                .setMessage("${getString(R.string.mm_tagline)}\n\n${getString(R.string.mm_growth_message)}")
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
    }
}
