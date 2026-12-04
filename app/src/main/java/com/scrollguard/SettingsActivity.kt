package com.scrollguard

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.scrollguard.data.ScrollGuardDatabase
import com.scrollguard.databinding.ActivitySettingsBinding
import com.scrollguard.nearby.BluetoothTransport
import com.scrollguard.nearby.FamilyLinkStore
import com.scrollguard.nearby.LanTransport
import com.scrollguard.nearby.TransportKind
import com.scrollguard.protection.UninstallProtection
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

    private val bluetoothPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            FamilyLinkStore.setManualTransport(this, TransportKind.BLUETOOTH)
        } else {
            Toast.makeText(this, R.string.bluetooth_permission_rationale, Toast.LENGTH_LONG).show()
        }
        updateConnectionMethodLabel()
    }

    private val releaseVerifyLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val released = UninstallProtection.releaseDeviceOwner(this)
            if (released) {
                Toast.makeText(this, R.string.device_owner_released, Toast.LENGTH_SHORT).show()
            }
            updateUninstallProtectionUI()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdge(binding.root)

        binding.toolbar.setNavigationOnClickListener { finish() }

        val pkgInfo = runCatching { packageManager.getPackageInfo(packageName, 0) }.getOrNull()
        val version = pkgInfo?.versionName ?: "1.0"
        val versionCode = pkgInfo?.longVersionCode ?: 1L
        binding.tvAboutVersion.text = "${getString(R.string.ui_version_format, version)} ($versionCode)"

        setupAppearance()
        setupMotivation()
        setupFamilyConnection()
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
        updateUninstallProtectionUI()
        updateConnectionMethodLabel()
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
            val categories = com.scrollguard.ui.motivation.MotivationalLibrary.CATEGORIES.keys.toTypedArray()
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

        binding.rowPersonalization.setOnClickListener {
            startActivity(
                Intent(this, com.scrollguard.onboarding.PersonalizationActivity::class.java)
                    .putExtra(com.scrollguard.onboarding.PersonalizationActivity.EXTRA_EDIT, true)
            )
        }
    }

    private fun setupFamilyConnection() {
        updateConnectionMethodLabel()
        binding.rowConnectionMethod.setOnClickListener {
            val lanOk = LanTransport.isAvailable(this)
            val btOk = BluetoothTransport.isAvailable(this)
            val options = arrayOf(
                getString(R.string.connection_automatic),
                "${getString(R.string.connection_wifi_hotspot)} (${if (lanOk) "Available" else "Off"})",
                "${getString(R.string.connection_bluetooth)} (${if (btOk) "Available" else "Permission / Off"})"
            )
            val currentIdx = when (FamilyLinkStore.manualTransport(this)) {
                null -> 0
                TransportKind.LAN -> 1
                TransportKind.BLUETOOTH -> 2
                else -> 0
            }
            AlertDialog.Builder(this)
                .setTitle(R.string.settings_connection_method)
                .setSingleChoiceItems(options, currentIdx) { dialog, which ->
                    dialog.dismiss()
                    when (which) {
                        0 -> {
                            FamilyLinkStore.setManualTransport(this, null)
                            updateConnectionMethodLabel()
                        }
                        1 -> {
                            FamilyLinkStore.setManualTransport(this, TransportKind.LAN)
                            updateConnectionMethodLabel()
                        }
                        2 -> selectBluetoothTransport()
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun selectBluetoothTransport() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            AlertDialog.Builder(this)
                .setTitle(R.string.connection_bluetooth)
                .setMessage(R.string.bluetooth_permission_rationale)
                .setPositiveButton(R.string.setup_step_allow) { _, _ ->
                    bluetoothPermLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        } else {
            FamilyLinkStore.setManualTransport(this, TransportKind.BLUETOOTH)
            updateConnectionMethodLabel()
        }
    }

    private fun updateConnectionMethodLabel() {
        val label = when (FamilyLinkStore.manualTransport(this)) {
            null -> getString(R.string.connection_automatic)
            TransportKind.LAN -> getString(R.string.connection_wifi_hotspot)
            TransportKind.BLUETOOTH -> getString(R.string.connection_bluetooth)
            else -> getString(R.string.connection_automatic)
        }
        val lan = if (LanTransport.isAvailable(this)) "Wi-Fi ready" else "Wi-Fi off"
        val bt = if (BluetoothTransport.isAvailable(this)) "Bluetooth ready" else "Bluetooth off"
        binding.tvConnectionMethodSummary.text = "$label • $lan, $bt"
    }

    private fun updateUninstallProtectionUI() {
        val st = UninstallProtection.state(this)
        binding.tvUninstallProtectionSummary.text = when (st.level) {
            UninstallProtection.Level.NONE -> getString(R.string.protection_level_none)
            UninstallProtection.Level.ADMIN_FRICTION -> getString(R.string.protection_level_admin)
            UninstallProtection.Level.DEVICE_OWNER_BLOCKED -> getString(R.string.protection_level_device_owner)
        }
        binding.rowUninstallProtection.setOnClickListener {
            when (st.level) {
                UninstallProtection.Level.NONE -> {
                    startActivity(Intent(this, SetupGuideActivity::class.java))
                }
                UninstallProtection.Level.ADMIN_FRICTION -> {
                    Toast.makeText(this, R.string.protection_level_admin, Toast.LENGTH_LONG).show()
                }
                UninstallProtection.Level.DEVICE_OWNER_BLOCKED -> {
                    AlertDialog.Builder(this)
                        .setTitle(R.string.settings_uninstall_protection)
                        .setMessage(R.string.protection_level_device_owner)
                        .setPositiveButton(R.string.release_device_owner) { _, _ ->
                            releaseVerifyLauncher.launch(
                                PinActivity.createIntent(
                                    this,
                                    com.scrollguard.commitment.RequestedOperation.RELEASE_DEVICE_OWNER
                                )
                            )
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
            }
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
            if (ParentalControlState.isPaired && ParentalControlState.role == "child") {
                Toast.makeText(this, R.string.ui_rule_set_by_parent, Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            AlertDialog.Builder(this)
                .setTitle(R.string.settings_clear_local_data)
                .setMessage(R.string.settings_clear_local_confirm)
                .setPositiveButton(R.string.delete) { _, _ ->
                    lifecycleScope.launch(Dispatchers.IO) {
                        val db = ScrollGuardDatabase.getDatabase(applicationContext)
                        db.clearAllTables()
                        TimerState.reset(applicationContext)
                        com.scrollguard.commitment.CommitmentChallengeEngine.clearPersisted(applicationContext)
                        withContext(Dispatchers.Main) {
                            Toast.makeText(this@SettingsActivity, R.string.settings_local_data_cleared, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        binding.rowAbout.setOnClickListener {
            val health = AppRulesRepository.health.value
            val pkgInfo = runCatching { packageManager.getPackageInfo(packageName, 0) }.getOrNull()
            val sanitizedSummary = buildString {
                appendLine("App: MinuteMine ${pkgInfo?.versionName ?: "1.0"} (${pkgInfo?.longVersionCode ?: 1L})")
                appendLine("Android API: ${Build.VERSION.SDK_INT}")
                appendLine("Protection: ${health.level.name} (a11y=${health.accessibilityState})")
                appendLine("Paired: ${ParentalControlState.isPaired} (role=${ParentalControlState.role ?: "none"})")
                appendLine("Commitment Mode: ${com.scrollguard.commitment.CommitmentVerificationPrefs.getMode(this@SettingsActivity).name}")
            }
            AlertDialog.Builder(this)
                .setIcon(R.drawable.ic_minutemine_mark)
                .setTitle(R.string.app_name)
                .setMessage("${getString(R.string.mm_tagline)}\n\n${getString(R.string.mm_growth_message)}\n\n$sanitizedSummary")
                .setNeutralButton("Copy Diagnostics") { _, _ ->
                    val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("MinuteMine Diagnostics", sanitizedSummary))
                    Toast.makeText(this, "Sanitized diagnostics copied", Toast.LENGTH_SHORT).show()
                }
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
    }
}
