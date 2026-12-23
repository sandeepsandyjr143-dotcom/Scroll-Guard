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
        val versionCode = pkgInfo?.let { androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(it) } ?: 1L
        binding.tvAboutVersion.text = getString(R.string.ui_version_code_format, getString(R.string.ui_version_format, version), versionCode)

        setupAppearance()
        setupMotivation()
        setupCommitmentMode()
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
        val promise = com.scrollguard.ui.promise.PersonalPromiseStore.get(this)
        binding.tvPersonalPromiseSummary.text = if (promise.isNullOrEmpty()) {
            getString(R.string.promise_settings_empty)
        } else {
            promise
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
        binding.rowPersonalPromise.setOnClickListener {
            startActivity(Intent(this, com.scrollguard.ui.promise.PersonalPromiseActivity::class.java))
        }
        binding.rowQuietNotifications.setOnClickListener {
            startActivity(Intent(this, com.scrollguard.ui.notifications.QuietNotificationSettingsActivity::class.java))
        }
        binding.rowSleepGuide.setOnClickListener {
            startActivity(Intent(this, com.scrollguard.ui.sleep.SleepOnboardingActivity::class.java))
        }
        // Family is reachable from Home and here (the 4-tab nav has no Family tab).
        binding.rowFamily.setOnClickListener { startActivity(FamilyNavigation.entryIntent(this)) }
        if (!resources.getBoolean(R.bool.family_available)) binding.rowFamily.visibility = android.view.View.GONE
    }

    private fun commitmentModeLabel(mode: com.scrollguard.commitment.CommitmentSettings.Mode): String = getString(
        when (mode) {
            com.scrollguard.commitment.CommitmentSettings.Mode.OFF -> R.string.commitment_mode_off
            com.scrollguard.commitment.CommitmentSettings.Mode.ARITHMETIC -> R.string.commitment_mode_arithmetic
            com.scrollguard.commitment.CommitmentSettings.Mode.ACCESSIBLE -> R.string.commitment_mode_accessible
        }
    )

    /** Turning verification off while limits are committed: the challenge applies it (once). */
    private val turnOffChallenge = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        binding.tvCommitmentMode.text = commitmentModeLabel(com.scrollguard.commitment.CommitmentSettings.mode(this))
    }

    /** Commitment verification. On for a fresh install (DEC22); never applies to parent-managed rules. */
    private fun setupCommitmentMode() {
        val settings = com.scrollguard.commitment.CommitmentSettings
        binding.tvCommitmentMode.text = commitmentModeLabel(settings.mode(this))
        binding.rowCommitmentMode.setOnClickListener {
            val modes = arrayOf(com.scrollguard.commitment.CommitmentSettings.Mode.OFF, com.scrollguard.commitment.CommitmentSettings.Mode.ARITHMETIC, com.scrollguard.commitment.CommitmentSettings.Mode.ACCESSIBLE)
            val labels = modes.map { commitmentModeLabel(it) }.toTypedArray()
            val current = modes.indexOf(settings.mode(this)).coerceAtLeast(0)
            AlertDialog.Builder(this)
                .setTitle(R.string.commitment_mode_title)
                .setSingleChoiceItems(labels, current) { dialog, which ->
                    dialog.dismiss()
                    lifecycleScope.launch {
                        val result = withContext(Dispatchers.IO) { settings.setMode(applicationContext, modes[which]) }
                        if (result is com.scrollguard.commitment.CommitmentSettings.ChangeResult.RefusedCommitmentActive) {
                            // Not a dead end and not a bypass: the same verification as any other
                            // weakening of a personal commitment.
                            turnOffChallenge.launch(PinActivity.intentFor(this@SettingsActivity,
                                com.scrollguard.commitment.CommitmentOperation.TurnOffVerification))
                        }
                        binding.tvCommitmentMode.text = commitmentModeLabel(settings.mode(this@SettingsActivity))
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
        binding.rowCommitmentMode.contentDescription = getString(R.string.commitment_mode_title)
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

    /** Final UI/UX §4: uninstall protection is for a device an authorized parent manages. */
    private fun managedByParent(): Boolean =
        com.scrollguard.nearby.NearbyChild.isPaired(this) ||
            (ParentalControlState.isPaired && ParentalControlState.role == "child")

    private fun uninstallStatusText(): String {
        val owner = UninstallProtection.state(this).level == UninstallProtection.Level.DEVICE_OWNER_BLOCKED
        return getString(when (UninstallProtection.status(this)) {
            UninstallProtection.Status.UNSUPPORTED -> R.string.uninstall_status_unsupported
            UninstallProtection.Status.DISABLED -> R.string.uninstall_status_disabled
            UninstallProtection.Status.AUTHORIZATION_REQUIRED -> R.string.uninstall_status_auth_required
            UninstallProtection.Status.ENABLED -> if (owner) R.string.uninstall_status_enabled_owner else R.string.uninstall_status_enabled
            UninstallProtection.Status.FAILED -> R.string.uninstall_status_failed
            UninstallProtection.Status.RECOVERY_REQUIRED -> R.string.uninstall_status_recovery
        })
    }

    private fun updateUninstallProtectionUI() {
        val st = UninstallProtection.state(this)
        if (st.level == UninstallProtection.Level.NONE && !managedByParent()) {
            // No personal uninstall trap: offered only once a parent manages this device.
            binding.tvUninstallProtectionSummary.setText(R.string.protection_family_only)
            binding.rowUninstallProtection.setOnClickListener {
                AlertDialog.Builder(this)
                    .setTitle(R.string.settings_uninstall_protection)
                    .setMessage(R.string.protection_family_only_body)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
            return
        }
        // Real status only (DEC22 item 5): never "enabled" unless Android reports it.
        binding.tvUninstallProtectionSummary.text = uninstallStatusText()
        binding.rowUninstallProtection.setOnClickListener {
            when (st.level) {
                UninstallProtection.Level.NONE -> {
                    startActivity(Intent(this, SetupGuideActivity::class.java))
                }
                UninstallProtection.Level.ADMIN_FRICTION -> {
                    Toast.makeText(this, uninstallStatusText(), Toast.LENGTH_LONG).show()
                }
                UninstallProtection.Level.DEVICE_OWNER_BLOCKED -> {
                    AlertDialog.Builder(this)
                        .setTitle(R.string.settings_uninstall_protection)
                        .setMessage(R.string.protection_level_device_owner)
                        .setPositiveButton(R.string.release_device_owner) { _, _ ->
                            // DEC04 contracts §8: device credential, never PIN/arithmetic. The gate in
                            // UninstallProtection.releaseDeviceOwner() makes the final decision.
                            com.scrollguard.protection.OwnerReleaseGate.prepare(this)
                            val confirm = getSystemService(android.app.KeyguardManager::class.java)
                                ?.createConfirmDeviceCredentialIntent(getString(R.string.release_device_owner), null)
                            if (confirm != null) releaseVerifyLauncher.launch(confirm)
                            else {
                                if (UninstallProtection.releaseDeviceOwner(this)) {
                                    Toast.makeText(this, R.string.device_owner_released, Toast.LENGTH_SHORT).show()
                                }
                                updateUninstallProtectionUI()
                            }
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
            startActivity(Intent(this, com.scrollguard.ui.privacy.PrivacyCentreActivity::class.java))
        }

        binding.rowClearLocalData.setOnClickListener {
            // Clearing Room and the timer would remove parent rules on a child device and end a
            // committed session without verification: refuse both (DEC04 §7, §9).
            if (com.scrollguard.protection.OwnerReleaseGate.isPairedChild(this)) {
                Toast.makeText(this, R.string.ui_rule_set_by_parent, Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            if (com.scrollguard.commitment.CommitmentSettings.isEnabled(this) && TimerState.isRunning()) {
                Toast.makeText(this, R.string.settings_clear_refused_commitment, Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            // Clearing Room deletes every personal rule at once: with verification on that would be
            // an unverified removal of committed limits (DEC22 owner P0, alternate-path bypass).
            if (com.scrollguard.commitment.CommitmentSettings.isEnabled(this)) {
                lifecycleScope.launch {
                    if (AppRulesRepository.hasPersonalRules(applicationContext)) {
                        Toast.makeText(this@SettingsActivity, R.string.settings_clear_refused_rules, Toast.LENGTH_LONG).show()
                    } else confirmClearLocalData()
                }
                return@setOnClickListener
            }
            confirmClearLocalData()
        }
        setupAbout()
    }

    private fun confirmClearLocalData() {
            AlertDialog.Builder(this)
                .setTitle(R.string.settings_clear_local_data)
                .setMessage(R.string.settings_clear_local_confirm)
                .setPositiveButton(R.string.delete) { _, _ ->
                    lifecycleScope.launch(Dispatchers.IO) {
                        val db = ScrollGuardDatabase.getDatabase(applicationContext)
                        db.clearAllTables()
                        TimerState.reset(applicationContext)
                        com.scrollguard.commitment.CommitmentRepository.clearPersisted(applicationContext)
                        withContext(Dispatchers.Main) {
                            Toast.makeText(this@SettingsActivity, R.string.settings_local_data_cleared, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
    }

    private fun setupAbout() {
        binding.rowAbout.setOnClickListener {
            // Sanitized diagnostics: versions and protection state only. No app names, usage,
            // account identifiers or family identifiers.
            val health = AppRulesRepository.health.value
            val pkgInfo = runCatching { packageManager.getPackageInfo(packageName, 0) }.getOrNull()
            val code = pkgInfo?.let { androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(it) } ?: 1L
            val summary = getString(
                R.string.settings_diagnostics_format,
                pkgInfo?.versionName ?: "1.0", code, Build.VERSION.SDK_INT,
                health.level.name, health.accessibilityState.toString(),
                com.scrollguard.protection.OwnerReleaseGate.isPairedChild(this),
                com.scrollguard.commitment.CommitmentSettings.mode(this).name
            )
            AlertDialog.Builder(this)
                .setIcon(R.drawable.ic_minutemine_mark)
                .setTitle(R.string.app_name)
                .setMessage("${getString(R.string.mm_tagline)}\n\n${getString(R.string.mm_growth_message)}\n\n$summary")
                .setNeutralButton(R.string.settings_copy_diagnostics) { _, _ ->
                    val cm = getSystemService(android.content.ClipboardManager::class.java)
                    cm?.setPrimaryClip(android.content.ClipData.newPlainText(getString(R.string.app_name), summary))
                    Toast.makeText(this, R.string.settings_diagnostics_copied, Toast.LENGTH_SHORT).show()
                }
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
    }
}
